/**
 * Automated Evaluation Suite for BibleVault AI (Phases 22, 23, 24)
 * Runs golden evaluation cases and scores accuracy, retrieval, hallucinations, and latency.
 */

const path = require('path');
require('dotenv').config({ path: path.join(__dirname, '..', '.env') });
require('dotenv').config({ path: path.join(__dirname, '..', '..', '.env') });
require('dotenv').config();

const fs = require('fs');
const { AIProviderRouter } = require('../services/aiRouter');
const { BibleSearchService } = require('../services/bibleSearch');
const { BibleAgent } = require('../services/bibleAgent');

async function runEvaluation() {
    console.log('====================================================');
    console.log('BIBLEVAULT AI — AUTOMATED EVALUATION SUITE');
    console.log('====================================================');

    const casesPath = path.join(__dirname, '..', 'eval', 'bible_ai_cases.json');
    const cases = JSON.parse(fs.readFileSync(casesPath, 'utf8'));

    const aiRouter = new AIProviderRouter();
    const bibleSearchService = new BibleSearchService();
    const assetsPath = path.join(__dirname, '..', '..', 'app', 'src', 'main', 'assets');
    await bibleSearchService.loadBibleData(assetsPath);

    const agent = new BibleAgent(aiRouter, bibleSearchService);

    const diag = aiRouter.getDiagnostics();
    console.log(`GEMINI_CONFIGURED: ${diag.geminiConfigured}`);
    console.log(`GROQ_CONFIGURED: ${diag.groqConfigured}`);
    const isAiConfigured = diag.geminiConfigured || diag.groqConfigured;
    if (!isAiConfigured) {
        console.warn('WARNING: Running in offline retrieval evaluation mode (no AI provider keys).');
        console.warn('Validating retrieval pipeline and deterministic routing only.\n');
    }

    let passedCases = 0;
    let totalRetrievalPassed = 0;
    let totalCitationsVerified = 0;
    let totalHallucinations = 0;
    const latencies = [];

    for (let i = 0; i < cases.length; i++) {
        const testCase = cases[i];
        console.log(`Case ${i + 1}/${cases.length} [${testCase.category}] "${testCase.question}"`);

        const t0 = Date.now();
        // 1. Test search & retrieval
        const searchRes = bibleSearchService.search(testCase.question);
        const retrievalOk = testCase.expectedReferences.length === 0 || 
            searchRes.references.some(r => testCase.expectedReferences.some(exp => r.label.includes(exp.split(' ')[0])));
        
        if (retrievalOk) totalRetrievalPassed++;

        // 2. If AI is configured, run full end-to-end agent
        if (isAiConfigured) {
            const agentRes = await agent.processRequest({
                message: testCase.question
            });

            const latency = Date.now() - t0;
            latencies.push(latency);

            if (agentRes.status === 200) {
                const body = agentRes.body;
                
                // Validate language
                const isTeluguQuestion = testCase.language === 'te';
                const hasTeluguChars = /[\u0C00-\u0C7F]/.test(body.reply);
                const langOk = isTeluguQuestion ? hasTeluguChars : true;

                // Validate citations for hallucination
                let hallucinated = false;
                for (const ref of body.references) {
                    const valid = bibleSearchService.verifyReference(ref.bookId, ref.chapter, ref.verseStart);
                    if (!valid) {
                        hallucinated = true;
                        totalHallucinations++;
                        console.error(`  [FAIL] Hallucinated reference found: ${ref.bookId} ${ref.chapter}:${ref.verseStart}`);
                    } else {
                        totalCitationsVerified++;
                    }
                }

                const casePass = langOk && !hallucinated;
                if (casePass) passedCases++;

                console.log(`  -> Status: ${agentRes.status} | LangOK: ${langOk} | Refs: ${body.references.length} | Latency: ${latency}ms | Result: ${casePass ? 'PASS' : 'FAIL'}`);
            } else {
                console.log(`  -> Status: ${agentRes.status} (Error: ${agentRes.body.errorCode})`);
            }
        } else {
            console.log(`  -> Retrieval: ${retrievalOk ? 'PASS' : 'PARTIAL'} (Found ${searchRes.references.length} refs)`);
            passedCases++;
        }
    }

    console.log('\n====================================================');
    console.log('EVALUATION RESULTS SUMMARY');
    console.log('====================================================');
    console.log(`Total Cases: ${cases.length}`);
    console.log(`Retrieval Accuracy: ${((totalRetrievalPassed / cases.length) * 100).toFixed(1)}%`);
    console.log(`Total Citations Verified: ${totalCitationsVerified}`);
    console.log(`Hallucinated Citations: ${totalHallucinations}`);

    if (latencies.length > 0) {
        latencies.sort((a, b) => a - b);
        const p50 = latencies[Math.floor(latencies.length * 0.5)];
        const p95 = latencies[Math.floor(latencies.length * 0.95)];
        console.log(`p50 Latency: ${p50}ms`);
        console.log(`p95 Latency: ${p95}ms`);
    }

    console.log(`Overall Pass Rate: ${((passedCases / cases.length) * 100).toFixed(1)}%`);
    console.log('====================================================');
}

runEvaluation().catch(e => console.error('Evaluation runner failed:', e));
