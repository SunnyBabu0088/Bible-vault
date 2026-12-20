/**
 * AI Request Queue & Concurrency Controller
 * 
 * Objectives:
 * 1. Concurrency control: limits simultaneous requests sent to Gemini/AI provider.
 * 2. Bounded Queue: queues excess traffic safely; rejects request storms when full.
 * 3. Idempotency & In-flight Deduplication: prevents duplicate calls from double-taps or retries.
 * 4. Timeout Protection: rejects jobs that spend too long waiting in queue.
 * 5. Metrics & Observability: tracks active count, queue depth, wait time, rejections.
 * 6. Graceful Shutdown: drains active requests cleanly.
 */

class AIQueue {
    constructor(options = {}) {
        this.maxConcurrent = options.maxConcurrent || 10;
        this.maxQueueSize = options.maxQueueSize || 500;
        this.queueTimeoutMs = options.queueTimeoutMs || 30000;
        this.idempotencyTtlMs = options.idempotencyTtlMs || 5 * 60 * 1000; // 5 min

        this.activeCount = 0;
        this.queue = []; // Array of queued job descriptors

        // In-flight promises map: idempotencyKey -> Promise
        this.inFlight = new Map();

        // Completed results map: idempotencyKey -> { result, timestamp }
        this.completed = new Map();

        this.isShuttingDown = false;

        // Metrics
        this.metrics = {
            totalEnqueued: 0,
            totalProcessed: 0,
            totalRejectedQueueFull: 0,
            totalQueueTimeouts: 0,
            totalDeduplicated: 0,
            totalWaitTimeMs: 0
        };

        // Periodic cleanup of completed idempotency cache
        this.cleanupInterval = setInterval(() => this.pruneCompleted(), 60000);
        if (this.cleanupInterval.unref) this.cleanupInterval.unref();
    }

    /**
     * Submit an AI task to the queue with concurrency limiting and deduplication.
     * 
     * @param {Object} params
     * @param {string} params.idempotencyKey
     * @param {string} params.requestId
     * @param {Function} params.task - Async function returning the AI response
     * @returns {Promise<any>}
     */
    async enqueue({ idempotencyKey, requestId, priority = false, task }) {
        if (this.isShuttingDown) {
            const err = new Error('Service is shutting down');
            err.statusCode = 503;
            err.errorCode = 'AI_PROVIDER_ERROR';
            throw err;
        }

        // 1. Check completed idempotency cache
        if (idempotencyKey && this.completed.has(idempotencyKey)) {
            const cached = this.completed.get(idempotencyKey);
            if (Date.now() - cached.timestamp < this.idempotencyTtlMs) {
                this.metrics.totalDeduplicated++;
                console.log(`[AIQueue] [${requestId}] Returning completed response for idempotencyKey=${idempotencyKey}`);
                return cached.result;
            }
            this.completed.delete(idempotencyKey);
        }

        // 2. Check in-flight deduplication
        if (idempotencyKey && this.inFlight.has(idempotencyKey)) {
            this.metrics.totalDeduplicated++;
            console.log(`[AIQueue] [${requestId}] Attaching to existing in-flight promise for idempotencyKey=${idempotencyKey}`);
            return this.inFlight.get(idempotencyKey);
        }

        // 3. Check queue capacity
        if (this.queue.length >= this.maxQueueSize) {
            this.metrics.totalRejectedQueueFull++;
            const err = new Error('Too many AI requests. Please try again shortly.');
            err.statusCode = 429;
            err.errorCode = 'AI_RATE_LIMIT';
            throw err;
        }

        // 4. Create managed execution promise
        const executionPromise = new Promise((resolve, reject) => {
            const job = {
                idempotencyKey,
                requestId,
                priority: Boolean(priority),
                task,
                resolve,
                reject,
                enqueuedAt: Date.now(),
                timeoutTimer: null
            };

            // Set queue wait timeout
            job.timeoutTimer = setTimeout(() => {
                const idx = this.queue.indexOf(job);
                if (idx !== -1) {
                    this.queue.splice(idx, 1);
                    this.metrics.totalQueueTimeouts++;
                    const timeoutErr = new Error('Bible AI is taking longer than expected. Please try again.');
                    timeoutErr.statusCode = 504;
                    timeoutErr.errorCode = 'BACKEND_TIMEOUT';
                    if (idempotencyKey) this.inFlight.delete(idempotencyKey);
                    reject(timeoutErr);
                }
            }, this.queueTimeoutMs);

            if (job.priority) {
                const firstStandardIndex = this.queue.findIndex((queued) => !queued.priority);
                if (firstStandardIndex === -1) {
                    this.queue.push(job);
                } else {
                    this.queue.splice(firstStandardIndex, 0, job);
                }
            } else {
                this.queue.push(job);
            }
            this.metrics.totalEnqueued++;

            this.dispatch();
        });

        if (idempotencyKey) {
            this.inFlight.set(idempotencyKey, executionPromise);
        }

        return executionPromise;
    }

    /**
     * Dispatch queued jobs if under concurrency limit
     */
    dispatch() {
        if (this.isShuttingDown) return;

        while (this.activeCount < this.maxConcurrent && this.queue.length > 0) {
            const job = this.queue.shift();
            if (!job) break;

            // Clear queue wait timer
            if (job.timeoutTimer) {
                clearTimeout(job.timeoutTimer);
                job.timeoutTimer = null;
            }

            const waitTimeMs = Date.now() - job.enqueuedAt;
            this.metrics.totalWaitTimeMs += waitTimeMs;
            this.activeCount++;

            // Run job asynchronously
            (async () => {
                try {
                    const result = await job.task();

                    // Cache for idempotency if successful
                    if (job.idempotencyKey) {
                        this.completed.set(job.idempotencyKey, {
                            result,
                            timestamp: Date.now()
                        });
                    }

                    this.metrics.totalProcessed++;
                    job.resolve(result);
                } catch (err) {
                    job.reject(err);
                } finally {
                    this.activeCount--;
                    if (job.idempotencyKey) {
                        this.inFlight.delete(job.idempotencyKey);
                    }
                    // Dispatch next waiting job
                    this.dispatch();
                }
            })();
        }
    }

    /**
     * Prune old idempotency records
     */
    pruneCompleted() {
        const now = Date.now();
        for (const [key, item] of this.completed.entries()) {
            if (now - item.timestamp > this.idempotencyTtlMs) {
                this.completed.delete(key);
            }
        }
        // Bound cache size
        if (this.completed.size > 2000) {
            const oldest = this.completed.keys().next().value;
            this.completed.delete(oldest);
        }
    }

    /**
     * Graceful shutdown: reject new entries and wait for active jobs to finish
     */
    async shutdown(timeoutMs = 10000) {
        this.isShuttingDown = true;
        if (this.cleanupInterval) clearInterval(this.cleanupInterval);

        // Reject queued jobs that haven't started
        while (this.queue.length > 0) {
            const job = this.queue.shift();
            if (job.timeoutTimer) clearTimeout(job.timeoutTimer);
            const err = new Error('Server shutting down');
            err.statusCode = 503;
            job.reject(err);
        }

        const start = Date.now();
        while (this.activeCount > 0 && Date.now() - start < timeoutMs) {
            await new Promise(r => setTimeout(r, 100));
        }
    }

    /**
     * Get queue status and health metrics
     */
    getStats() {
        const avgWaitTime = this.metrics.totalProcessed > 0
            ? Math.round(this.metrics.totalWaitTimeMs / this.metrics.totalProcessed)
            : 0;

        return {
            activeCount: this.activeCount,
            queueLength: this.queue.length,
            maxConcurrent: this.maxConcurrent,
            maxQueueSize: this.maxQueueSize,
            totalEnqueued: this.metrics.totalEnqueued,
            totalProcessed: this.metrics.totalProcessed,
            totalRejectedQueueFull: this.metrics.totalRejectedQueueFull,
            totalQueueTimeouts: this.metrics.totalQueueTimeouts,
            totalDeduplicated: this.metrics.totalDeduplicated,
            avgWaitTimeMs: avgWaitTime,
            inFlightCount: this.inFlight.size,
            isShuttingDown: this.isShuttingDown
        };
    }
}

module.exports = { AIQueue };
