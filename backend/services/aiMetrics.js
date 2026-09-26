/**
 * AI Metrics & Observability Collector
 * 
 * Responsibilities:
 * 1. Tracks request counts, statuses, and latencies across endpoints.
 * 2. Computes p50, p95, p99 latencies.
 * 3. Formats structured logs without ever exposing secrets.
 * 4. Provides sanitized metrics for administrative health check.
 */

class AIMetricsCollector {
    constructor() {
        this.totalRequests = 0;
        this.successfulRequests = 0;
        this.failedRequests = 0;
        this.rateLimitErrors = 0;
        this.timeoutErrors = 0;
        this.statusCounts = {};
        this.endpointCounts = {};
        this.modelCounts = {};

        // Sliding window of recent latencies (last 1000 requests)
        this.latencies = [];
        this.maxLatencies = 1000;

        this.startedAt = Date.now();
    }

    /**
     * Record a completed request
     */
    recordRequest({
        requestId,
        userId = 'anonymous',
        endpoint,
        model = 'unknown',
        status,
        latencyMs,
        cacheHit = false,
        error = null
    }) {
        this.totalRequests++;

        // Status code tracking
        this.statusCounts[status] = (this.statusCounts[status] || 0) + 1;
        if (status >= 200 && status < 300) {
            this.successfulRequests++;
        } else {
            this.failedRequests++;
        }

        if (status === 429) this.rateLimitErrors++;
        if (status === 408 || status === 504) this.timeoutErrors++;

        // Endpoint tracking
        this.endpointCounts[endpoint] = (this.endpointCounts[endpoint] || 0) + 1;

        // Model tracking
        this.modelCounts[model] = (this.modelCounts[model] || 0) + 1;

        // Latency record
        if (typeof latencyMs === 'number') {
            this.latencies.push(latencyMs);
            if (this.latencies.length > this.maxLatencies) {
                this.latencies.shift();
            }
        }

        // Safe structured log (NEVER logs keys or auth headers)
        const logEntry = {
            timestamp: new Date().toISOString(),
            requestId,
            userId: userId ? `${userId.slice(0, 8)}...` : 'anonymous',
            endpoint,
            model,
            status,
            latencyMs,
            cacheHit,
            error: error ? error.slice(0, 100) : null
        };

        if (status >= 500) {
            console.error('[AI Metrics] Error:', JSON.stringify(logEntry));
        } else {
            console.log('[AI Metrics] Info:', JSON.stringify(logEntry));
        }
    }

    /**
     * Compute percentile latencies
     */
    getPercentiles() {
        if (this.latencies.length === 0) {
            return { p50: 0, p95: 0, p99: 0, avg: 0 };
        }

        const sorted = [...this.latencies].sort((a, b) => a - b);
        const p50 = sorted[Math.floor(sorted.length * 0.50)] || 0;
        const p95 = sorted[Math.floor(sorted.length * 0.95)] || 0;
        const p99 = sorted[Math.floor(sorted.length * 0.99)] || 0;
        const sum = sorted.reduce((acc, val) => acc + val, 0);
        const avg = Math.round(sum / sorted.length);

        return { p50, p95, p99, avg };
    }

    /**
     * Get sanitized metrics snapshot
     */
    getSnapshot({ queueStats = {}, cacheStats = {}, circuitBreakerStatus = {} } = {}) {
        const uptimeSeconds = Math.floor((Date.now() - this.startedAt) / 1000);
        const latencies = this.getPercentiles();

        return {
            service: 'biblevault-backend',
            uptimeSeconds,
            totalRequests: this.totalRequests,
            successfulRequests: this.successfulRequests,
            failedRequests: this.failedRequests,
            rateLimitErrors: this.rateLimitErrors,
            timeoutErrors: this.timeoutErrors,
            statusCounts: this.statusCounts,
            endpointCounts: this.endpointCounts,
            modelCounts: this.modelCounts,
            latencyMs: latencies,
            queue: queueStats,
            cache: cacheStats,
            circuitBreaker: circuitBreakerStatus
        };
    }
}

const aiMetrics = new AIMetricsCollector();

module.exports = { aiMetrics, AIMetricsCollector };
