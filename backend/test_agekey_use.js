'use strict';
process.env.NODE_ENV = 'test';
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const {AgePolicyService} = require('./services/agePolicyService');
const {AgeVerificationProviderService} = require('./services/ageVerificationProviderService');
const {createAgeKeyUse} = require('./services/ageKeyUse');
const {privateKey,publicKey} = crypto.generateKeyPairSync('ec', {namedCurve:'P-256'});
const key = {...publicKey.export({format:'jwk'}),kid:'unit',alg:'ES256'};
const env = {AGEKEY_ENABLED:'true', AGEKEY_CLIENT_ID:'test',AGEKEY_REDIRECT_URI:'https://example.org/agekey/callback'};
const base = 'https://api.agekey.org/v1/oidc/use';
function sign(nonce, extra={}) {
    const now = Math.floor(Date.now()/1000);
    const encode = data => Buffer.from(JSON.stringify(data)).toString('base64url');
    const msg = encode({kid:'unit',alg:'ES256'})+'.'+encode({
        iss:base, aud:'test', iat:now, exp:now+120, nonce, age_thresholds:{18:true}, ...extra
    });
    return msg+'.'+crypto.sign('sha256',Buffer.from(msg),{key:privateKey,dsaEncoding:'ieee-p1363'}).toString('base64url');
}
async function run() {
    const policy = new AgePolicyService({mode:'memory'});
    let fetches=0;
    const adapter = createAgeKeyUse(policy,env,async url=>{
        assert.equal(url,'https://api.agekey.org/.well-known/jwks.json');
        fetches++;
        return {ok:true,json:async()=>({keys:[key]})};
    });
    const svc = new AgeVerificationProviderService({agePolicyService:policy,ageKeyAdapter:adapter});
    const verify = (userId,c,extra) => svc.verifyAndApply({userId,providerId:'agekey_oidc',assertion:sign(c.nonce,extra),nonce:c.nonce});
    assert.equal(createAgeKeyUse(policy,{}).isConfigured(),false);
    assert.equal(createAgeKeyUse(policy,{...env,AGEKEY_REDIRECT_URI:'http://localhost'}).isConfigured(),false);
    await policy.submitCorrectionRequest({userId:'test-a',requestedAgeBand:'ADULT_18_PLUS',reason:'Review requested'});
    const c = await svc.issueChallenge('test-a');
    const u = new URL(c.authorizationUrl);
    assert.equal(u.origin+u.pathname,base);
    assert.equal(u.searchParams.get('state'),c.state);
    assert.equal(u.searchParams.get('nonce'),c.nonce);
    assert.deepEqual(JSON.parse(u.searchParams.get('claims')),{age_thresholds:[18]});
    assert.equal(u.searchParams.get('response_mode'),'fragment');
    await assert.rejects(()=>verify('test-b',c),e=>e.errorCode==='AGE_CHALLENGE_INVALID');
    await assert.rejects(()=>verify('test-a',c,{age_thresholds:{18:'true'}}),e=>e.errorCode==='AGE_TOKEN_INVALID');
    await assert.rejects(()=>verify('test-a',c,{iat:1}),e=>e.errorCode==='AGE_TOKEN_INVALID');
    const approved = await verify('test-a',c);
    assert.equal(approved.agePolicy.verificationStatus,'verified');
    assert.equal(approved.agePolicy.adAgeEligible,false);
    assert.equal(approved.agePolicy.analyticsAgeEligible,false);
    assert.equal(Array.from(policy.memoryRequests.values())[0].status,'approved');
    assert.equal(fetches,1);
    const denied = await verify('test-b',await svc.issueChallenge('test-b'),{age_thresholds:{18:false}});
    assert.equal(denied.verificationState,'rejected');
    assert.equal(denied.agePolicy.verifiedAgeBand,null);
    const late = await svc.issueChallenge('test-c');
    await policy.revokeVerifiedEligibility({userId:'test-c',revokedBy:'test',reason:'manual review'});
    await assert.rejects(()=>verify('test-c',late),e=>e.errorCode==='AGE_CHALLENGE_BLOCKED');
    const outage = createAgeKeyUse(policy,env,async()=>{throw Error('test outage')});
    const ch = await outage.issueChallenge('other');
    assert.equal((await outage.verify({userId:'other',nonce:ch.nonce,assertion:sign(ch.nonce)})).status,'unavailable');
    console.log('PASS AgeKey use flow with local keys, mocked JWKS and in-memory policies');
}
run().catch(e=>{console.error(e);process.exitCode=1;});
