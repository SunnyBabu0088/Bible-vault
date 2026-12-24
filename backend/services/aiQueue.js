/**
 * AI Request Queue, Fair Scheduler & Single-Flight Deduplicator
 *
 * Guarantees:
 * 1. Concurrency control: limits simultaneous upstream AI calls (`maxConcurrent`).
 * 2. Bounded queue & backpressure: rejects excess traffic cleanly with 429 when full.
 * 3. Per-user fairness cap: prevents a single user from monopolizing capacity (`maxQueuedPerUser`).
 * 4. Anti-starvation priority: Pro requests get priority up to `proStarvationLimit` consecutive
 *    dispatches before dispatching the oldest waiting Free request.
 * 5. Idempotency & single-flight deduplication:
 *    - `idempotencyKey`: deduplicates double-taps/retries per user.
 *    - `singleFlightKey`: coalesces simultaneous identical, non-personalized Bible-study
 *      questions across users into a SINGLE upstream API call.
 * 6. Bounded timeout & observability: tracks p50/p95/max wait times, peaks, and rejections.
 * 7. Graceful shutdown: drains active calls cleanly and clears timers.
 */

function computePercentile(values, pct) {
    if (!values || values.length === 0) return 0;
    const sorted = values.slice().sort((a, b) => a - b);
    const idx = Math.min(sorted.length - 1, Math.max(0, Math.ceil((pct / 100) * sorted.length) - 1));
    return sorted[idx];
}

class AIQueue {
    constructor(options = {}) {
        this.maxConcurrent = options.maxConcurrent || 10;
        this.maxQueueSize = options.maxQueueSize || 500;
        this.maxQueuedPerUser = options.maxQueuedPerUser || 2;
        this.proStarvationLimit = options.proStarvationLimit || 3;
        this.queueTimeoutMs = options.queueTimeoutMs || 30000;
        this.idempotencyTtlMs = options.idempotencyTtlMs || 5 * 60 * 1000;
        this.canDispatchFn = options.canDispatchFn || null; // Optional async/sync rate-limit gate

        this.activeCount = 0;
        this.queue = [];
        this.consecutiveProDispatched = 0;
        this.wakeupTimer = null;

        this.inFlight = new Map();       // idempotencyKey -> Promise
        this.singleFlight = new Map();   // singleFlightKey -> Promise
        this.completed = new Map();      // idempotencyKey -> { result, timestamp }
        this.userQueueCounts = new Map(); // userId -> count in queue + active

        this.isShuttingDown = false;
        this.recentWaitTimes = [];

        this.metrics = {
            totalEnqueued: 0,
            totalProcessed: 0,
            totalRejectedQueueFull: 0,
            totalRejectedUserLimit: 0,
            totalRejectedCapacity: 0,
            totalQueueTimeouts: 0,
            totalDeduplicated: 0,
            totalSingleFlightHits: 0,
            totalWaitTimeMs: 0,
            peakQueueLength: 0,
            peakActiveCount: 0
        };

        this.cleanupInterval = setInterval(() => this.pruneCompleted(), 60000);
        if (this.cleanupInterval.unref) this.cleanupInterval.unref();
    }

    _incUser(userId) {
        if (!userId) return;
        this.userQueueCounts.set(userId, (this.userQueueCounts.get(userId) || 0) + 1);
    }

    _decUser(userId) {
        if (!userId) return;
        const next = (this.userQueueCounts.get(userId) || 1) - 1;
        if (next <= 0) this.userQueueCounts.delete(userId);
        else this.userQueueCounts.set(userId, next);
    }

    _recordWait(waitMs) {
        this.metrics.totalWaitTimeMs += waitMs;
        this.recentWaitTimes.push(waitMs);
        if (this.recentWaitTimes.length > 2000) {
            this.recentWaitTimes.shift();
        }
    }

    _scheduleWakeup(delayMs) {
        if (this.isShuttingDown || this.wakeupTimer) return;
        const safeDelay = Math.max(100, Math.min(delayMs || 500, 15000));
        this.wakeupTimer = setTimeout(() => {
            this.wakeupTimer = null;
            this.dispatch();
        }, safeDelay);
        if (this.wakeupTimer.unref) this.wakeupTimer.unref();
    }

    _pickNextJobIndex() {
        if (this.queue.length === 0) return -1;
        const firstProIdx = this.queue.findIndex((j) => j.priority);
        const firstFreeIdx = this.queue.findIndex((j) => !j.priority);

        if (firstProIdx === -1) return firstFreeIdx;
        if (firstFreeIdx === -1) return firstProIdx;

        // Weighted anti-starvation: after N consecutive Pro dispatches, serve 1 waiting Free request
        if (this.consecutiveProDispatched >= this.proStarvationLimit) {
            return firstFreeIdx;
        }
        return firstProIdx;
    }

    async enqueue({ idempotencyKey, singleFlightKey = null, userId = null, requestId, priority = false, task }) {
        if (this.isShuttingDown) {
            const err = new Error('Service is shutting down');
            err.statusCode = 503;
            err.errorCode = 'AI_PROVIDER_ERROR';
            throw err;
        }

        // 1. Completed idempotency cache (per-user retry)
        if (idempotencyKey && this.completed.has(idempotencyKey)) {
            const cached = this.completed.get(idempotencyKey);
            if (Date.now() - cached.timestamp < this.idempotencyTtlMs) {
                this.metrics.totalDeduplicated++;
                return cached.result;
            }
            this.completed.delete(idempotencyKey);
        }

        // 2. Per-user in-flight deduplication
        if (idempotencyKey && this.inFlight.has(idempotencyKey)) {
            this.metrics.totalDeduplicated++;
            return this.inFlight.get(idempotencyKey);
        }

        // 3. Cross-user single-flight coalescing ONLY for identical non-personalized Bible questions
        if (singleFlightKey && this.singleFlight.has(singleFlightKey)) {
            this.metrics.totalSingleFlightHits++;
            const sharedPromise = this.singleFlight.get(singleFlightKey);
            const res = await sharedPromise;
            if (idempotencyKey && res && res.status === 200) {
                this.completed.set(idempotencyKey, { result: res, timestamp: Date.now() });
            }
            return res;
        }

        // 4. Per-user anti-monopolization cap
        if (userId && (this.userQueueCounts.get(userId) || 0) >= this.maxQueuedPerUser) {
            this.metrics.totalRejectedUserLimit++;
            const err = new Error('You already have requests waiting. Please wait for your current answer to complete.');
            err.statusCode = 429;
            err.errorCode = 'AI_USER_QUEUE_LIMIT';
            throw err;
        }

        // 5. Global bounded queue backpressure
        if (this.queue.length >= this.maxQueueSize) {
            this.metrics.totalRejectedQueueFull++;
            const err = new Error('Too many AI requests right now. Please try again shortly.');
            err.statusCode = 429;
            err.errorCode = 'AI_RATE_LIMIT';
            throw err;
        }

        // 6. Managed execution promise
        const executionPromise = new Promise((resolve, reject) => {
            const job = {
                idempotencyKey,
                singleFlightKey,
                userId,
                requestId,
                priority: Boolean(priority),
                task,
                resolve,
                reject,
                enqueuedAt: Date.now(),
                timeoutTimer: null
            };

            job.timeoutTimer = setTimeout(() => {
                const idx = this.queue.indexOf(job);
                if (idx !== -1) {
                    this.queue.splice(idx, 1);
                    this._decUser(job.userId);
                    this.metrics.totalQueueTimeouts++;
                    const timeoutErr = new Error('Bible AI is busy right now. Please try again shortly.');
                    timeoutErr.statusCode = 504;
                    timeoutErr.errorCode = 'BACKEND_TIMEOUT';
                    if (idempotencyKey) this.inFlight.delete(idempotencyKey);
                    if (singleFlightKey) this.singleFlight.delete(singleFlightKey);
                    reject(timeoutErr);
                }
            }, this.queueTimeoutMs);

            this._incUser(userId);
            this.queue.push(job);
            this.metrics.totalEnqueued++;
            if (this.queue.length > this.metrics.peakQueueLength) {
                this.metrics.peakQueueLength = this.queue.length;
            }

            this.dispatch();
        });

        if (idempotencyKey) {
            this.inFlight.set(idempotencyKey, executionPromise);
        }
        if (singleFlightKey) {
            this.singleFlight.set(singleFlightKey, executionPromise);
        }

        return executionPromise;
    }

    dispatch() {
        if (this.isShuttingDown) return;

        while (this.activeCount < this.maxConcurrent && this.queue.length > 0) {
            if (this.canDispatchFn) {
                const gate = this.canDispatchFn();
                if (gate && gate.allowed === false) {
                    this._scheduleWakeup(gate.retryAfterMs || 500);
                    return;
                }
            }

            const idx = this._pickNextJobIndex();
            if (idx === -1) break;
            const [job] = this.queue.splice(idx, 1);
            if (!job) break;

            if (job.priority) {
                this.consecutiveProDispatched++;
            } else {
                this.consecutiveProDispatched = 0;
            }

            if (job.timeoutTimer) {
                clearTimeout(job.timeoutTimer);
                job.timeoutTimer = null;
            }

            const waitTimeMs = Date.now() - job.enqueuedAt;
            this._recordWait(waitTimeMs);
            this.activeCount++;
            if (this.activeCount > this.metrics.peakActiveCount) {
                this.metrics.peakActiveCount = this.activeCount;
            }

            (async () => {
                try {
                    const result = await job.task();
                    if (job.idempotencyKey && result && result.status === 200) {
                        this.completed.set(job.idempotencyKey, {
                            result,
                            timestamp: Date.now()
                        });
                    }
                    this.metrics.totalProcessed++;
                    job.resolve(result);
                } catch (err) {
                    if (err && err.errorCode === 'AI_PROVIDER_QUOTA_EXHAUSTED') {
                        this.metrics.totalRejectedCapacity++;
                    }
                    job.reject(err);
                } finally {
                    this.activeCount--;
                    this._decUser(job.userId);
                    if (job.idempotencyKey) this.inFlight.delete(job.idempotencyKey);
                    if (job.singleFlightKey) this.singleFlight.delete(job.singleFlightKey);
                    this.dispatch();
                }
            })();
        }
    }

    pruneCompleted() {
        const now = Date.now();
        for (const [key, item] of this.completed.entries()) {
            if (now - item.timestamp > this.idempotencyTtlMs) {
                this.completed.delete(key);
            }
        }
        while (this.completed.size > 2000) {
            const oldest = this.completed.keys().next().value;
            this.completed.delete(oldest);
        }
    }

    async shutdown(timeoutMs = 10000) {
        this.isShuttingDown = true;
        if (this.cleanupInterval) clearInterval(this.cleanupInterval);
        if (this.wakeupTimer) {
            clearTimeout(this.wakeupTimer);
            this.wakeupTimer = null;
        }

        while (this.queue.length > 0) {
            const job = this.queue.shift();
            if (job.timeoutTimer) clearTimeout(job.timeoutTimer);
            this._decUser(job.userId);
            if (job.idempotencyKey) this.inFlight.delete(job.idempotencyKey);
            if (job.singleFlightKey) this.singleFlight.delete(job.singleFlightKey);
            const err = new Error('Server shutting down');
            err.statusCode = 503;
            job.reject(err);
        }

        const start = Date.now();
        while (this.activeCount > 0 && Date.now() - start < timeoutMs) {
            await new Promise((r) => setTimeout(r, 50));
        }
    }

    getStats() {
        const avgWaitTime = this.metrics.totalProcessed > 0
            ? Math.round(this.metrics.totalWaitTimeMs / this.metrics.totalProcessed)
            : 0;

        return {
            activeCount: this.activeCount,
            queueLength: this.queue.length,
            maxConcurrent: this.maxConcurrent,
            maxQueueSize: this.maxQueueSize,
            maxQueuedPerUser: this.maxQueuedPerUser,
            proStarvationLimit: this.proStarvationLimit,
            totalEnqueued: this.metrics.totalEnqueued,
            totalProcessed: this.metrics.totalProcessed,
            totalRejectedQueueFull: this.metrics.totalRejectedQueueFull,
            totalRejectedUserLimit: this.metrics.totalRejectedUserLimit,
            totalRejectedCapacity: this.metrics.totalRejectedCapacity,
            totalQueueTimeouts: this.metrics.totalQueueTimeouts,
            totalDeduplicated: this.metrics.totalDeduplicated,
            totalSingleFlightHits: this.metrics.totalSingleFlightHits,
            peakQueueLength: this.metrics.peakQueueLength,
            peakActiveCount: this.metrics.peakActiveCount,
            avgWaitTimeMs: avgWaitTime,
            p50WaitTimeMs: computePercentile(this.recentWaitTimes, 50),
            p95WaitTimeMs: computePercentile(this.recentWaitTimes, 95),
            maxWaitTimeMs: computePercentile(this.recentWaitTimes, 100),
            inFlightCount: this.inFlight.size,
            singleFlightCount: this.singleFlight.size,
            isShuttingDown: this.isShuttingDown
        };
    }
}

module.exports = { AIQueue };
