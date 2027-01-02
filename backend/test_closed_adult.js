const test = require('node:test');
const assert = require('node:assert/strict');
const {closedAdultTest} = require('./services/closedAdultTest');
const {AgePolicyService} = require('./services/agePolicyService');
const service = new AgePolicyService({mode:'memory'});
const gate = closedAdultTest({CLOSED_ADULT_TEST:'true', CLOSED_ADULT_TEST_UIDS:'a,b', CLOSED_AD_TEST_UIDS:'a,c'});
const adult = {declaredAgeBand:'ADULT_18_PLUS',verificationSource:'NONE',verificationStatus:'unverified'};
test('normal deployment unchanged',()=>assert.equal(closedAdultTest({})('a',adult),adult));
test('default deny when empty',()=>assert.equal(closedAdultTest({CLOSED_ADULT_TEST:'true'})('a',adult).aiAgeEligible,false));
test('declaration never writes verified or ad consent',async()=>{
    const p=await service.setDeclaredAgeBand({userId:'a',declaredAgeBand:'ADULT_18_PLUS'});
    assert.equal(p.aiAgeEligible,false);
    const t=gate('a',p);
    assert.ok(t.aiAgeEligible && t.adAgeEligible);
    assert.equal(t.isAgeVerified,false);
    assert.equal(t.personalizationAllowed,false);
    assert.equal((await service.getPolicy('a')).adAgeEligible,false);
});
test('separate ad eligibility',()=>assert.equal(gate('b',adult).adAgeEligible,false));
test('non-tester cannot use effective band',()=>{
    const p=gate('c',{...adult,effectiveEligibilityBand:'ADULT_18_PLUS'});
    assert.ok(!p.aiAgeEligible && !p.adAgeEligible && p.effectiveEligibilityBand==='UNKNOWN');
});
for(const band of ['UNKNOWN','UNDER_13','AGE_13_15','AGE_16_17'])
    test(band,()=>assert.equal(gate('a',{...adult,declaredAgeBand:band}).aiAgeEligible,false));
for(const status of ['pending_review','revoked','rejected','invalid'])
    test(status,()=>assert.equal(gate('a',{...adult,verificationStatus:status}).aiAgeEligible,false));
for(const key of ['storeUnavailable','requiresMandatoryVerification','hasConflictingAgeRecord'])
    test(key,()=>assert.equal(gate('a',{...adult,[key]:true}).aiAgeEligible,false));
test('Play age signal never authorizes ads',()=>assert.equal(gate('a',{...adult,verificationSource:'PLAY_AGE_SIGNALS'}).adAgeEligible,false));
test('minor cannot change declaration to adult',async()=>{
    await service.setDeclaredAgeBand({userId:'m',declaredAgeBand:'AGE_16_17'});
    await assert.rejects(service.setDeclaredAgeBand({userId:'m',declaredAgeBand:'ADULT_18_PLUS'}),{errorCode:'AGE_UPGRADE_NOT_ALLOWED'});
});
test('legacy pending review remains blocked after initial DOB',async()=>{
    const {computeRequestId}=require('./services/agePolicyService');
    const s=new AgePolicyService({mode:'memory'});
    s.memoryRequests.set(computeRequestId('a','ADULT_18_PLUS'),{status:'pending_review'});
    await s.setDeclaredAgeBand({userId:'a',declaredAgeBand:'ADULT_18_PLUS'});
    const p=gate('a',await s.getPolicy('a'));
    assert.equal(p.verificationStatus,'pending_review');
    assert.equal(p.aiAgeEligible,false);
});
test('first DOB cannot remove mandatory verification',async()=>{
    const s=new AgePolicyService({mode:'memory'});
    s.memoryPolicies.set('a',{requiresMandatoryVerification:true});
    await s.setDeclaredAgeBand({userId:'a',declaredAgeBand:'ADULT_18_PLUS'});
    assert.equal(gate('a',await s.getPolicy('a')).aiAgeEligible,false);
});
