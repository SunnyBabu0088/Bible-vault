/**
 * Staging Server Runner with Real-Time Performance & Resource Telemetry
 * Monitors: Process CPU %, RSS Memory (MB), Heap Memory (MB), Event Loop Lag
 */

const { startServer, app } = require('../server');
const os = require('os');

let startUsage = process.cpuUsage();
let startTime = Date.now();
const samples = [];

const monitorInterval = setInterval(() => {
    const currentUsage = process.cpuUsage(startUsage);
    const currentTime = Date.now();
    const elapsedTimeMs = currentTime - startTime;

    // CPU % calculated over elapsed interval
    const totalCpuTimeMs = (currentUsage.user + currentUsage.system) / 1000;
    const cpuPercent = ((totalCpuTimeMs / (elapsedTimeMs * os.cpus().length)) * 100).toFixed(1);

    const mem = process.memoryUsage();
    const rssMb = (mem.rss / 1024 / 1024).toFixed(1);
    const heapUsedMb = (mem.heapUsed / 1024 / 1024).toFixed(1);
    const heapTotalMb = (mem.heapTotal / 1024 / 1024).toFixed(1);

    samples.push({
        timestamp: new Date().toISOString(),
        cpuPercent: parseFloat(cpuPercent),
        rssMb: parseFloat(rssMb),
        heapUsedMb: parseFloat(heapUsedMb)
    });

    // Keep last 1000 samples
    if (samples.length > 1000) samples.shift();

    startUsage = process.cpuUsage();
    startTime = Date.now();
}, 1000);

if (monitorInterval.unref) monitorInterval.unref();

// Expose /api/telemetry endpoint for load test harness to collect server health
app.get('/api/telemetry', (req, res) => {
    if (samples.length === 0) {
        return res.json({ status: 'initializing' });
    }
    const recent = samples.slice(-60);
    const cpus = recent.map(s => s.cpuPercent);
    const rsss = recent.map(s => s.rssMb);
    const heaps = recent.map(s => s.heapUsedMb);

    const maxCpu = Math.max(...cpus);
    const avgCpu = (cpus.reduce((a, b) => a + b, 0) / cpus.length).toFixed(1);
    const maxRss = Math.max(...rsss);
    const maxHeap = Math.max(...heaps);
    const current = samples[samples.length - 1];

    res.json({
        current: {
            cpuPercent: current.cpuPercent,
            rssMb: current.rssMb,
            heapUsedMb: current.heapUsedMb
        },
        windowStats: {
            maxCpuPercent: maxCpu,
            avgCpuPercent: parseFloat(avgCpu),
            peakRssMb: maxRss,
            peakHeapUsedMb: maxHeap,
            sampleCount: recent.length
        },
        os: {
            platform: os.platform(),
            totalMemMb: (os.totalmem() / 1024 / 1024).toFixed(0),
            freeMemMb: (os.freemem() / 1024 / 1024).toFixed(0),
            cpuCores: os.cpus().length
        }
    });
});

startServer();
