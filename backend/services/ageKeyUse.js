'use strict';
const crypto = require('node:crypto');
const { AgePolicyError } = require('./agePolicyService');
const { AgeKeyOidcAdapter, verifySignedJwtWithKeys } = require('./ageVerificationProviderService');
const issuer = 'https://api.agekey.org/v1/oidc/use';
const jwks = 'https://api.agekey.org/.well-known/jwks.json';
const fail = () => new AgePolicyError('Invalid AgeKey result.', {
    statusCode: 401, errorCode: 'AGE_TOKEN_INVALID'
});

// Existing AgeKey only. Never initiate a paid creation or upgrade.
function createAgeKeyUse(policy, env = process.env, request = globalThis.fetch) {
    const clientId = env.AGEKEY_CLIENT_ID?.trim();
    const redirect = env.AGEKEY_REDIRECT_URI;
    if (env.AGEKEY_ENABLED !== 'true' || !clientId ||
        !/^https:\/\/[a-z0-9.-]+\/agekey\/callback$/.test(redirect || '')) {
        return new AgeKeyOidcAdapter({ enabled: false });
    }
    let cached, expires = 0, loading;
    async function keys() {
        if (cached && Date.now() < expires) return cached;
        if (!loading) loading = (async () => {
            const res = await request(jwks, { redirect: 'error', signal: AbortSignal.timeout(5000) });
            if (!res.ok) throw Error('AgeKey unavailable');
            const data = await res.json();
            if (!Array.isArray(data.keys) || !data.keys.length || data.keys.length > 64) throw Error('No trusted keys');
            cached = data.keys;
            expires = Date.now() + 300000;
            return cached;
        })().finally(() => { loading = null; });
        return loading;
    }
    const adapter = new AgeKeyOidcAdapter({
        enabled: true, clientId, issuer,
        firestoreDb: policy.firestoreDb, storeMode: policy.mode,
        jwtVerifier: async args => {
            let header;
            if (args.token.length > 16384) throw fail();
            try { header = JSON.parse(Buffer.from(args.token.split('.')[0], 'base64url')); }
            catch { throw fail(); }
            if (!header || typeof header.kid !== 'string' || !header.kid || header.crit ||
                !['RS256', 'ES256'].includes(header.alg)) throw fail();
            const matches = (await keys()).filter(k => k.kid === header.kid &&
                (!k.use || k.use === 'sig') && (!k.alg || k.alg === header.alg) &&
                (!k.key_ops || k.key_ops.includes('verify')) &&
                (header.alg === 'RS256' ? k.kty === 'RSA' : k.kty === 'EC' && k.crv === 'P-256'));
            if (matches.length !== 1) throw fail();
            const key = crypto.createPublicKey({key: matches[0], format:'jwk'});
            const map = Object.create(null);
            map[header.kid] = key.export({ format:'pem', type:'spki' });
            const p = verifySignedJwtWithKeys({ ...args, publicKeysByKid: map });
            const now = Math.floor(args.nowMs / 1000);
            if (!Number.isSafeInteger(p.iat) || p.iat < now - 330 || p.iat > now + 30 ||
                p.exp <= p.iat || (p.nbf !== undefined && (!Number.isSafeInteger(p.nbf) || p.nbf > now + 30)) ||
                (Array.isArray(p.aud) && p.aud.length > 1 && p.azp !== clientId) ||
                (p.azp !== undefined && p.azp !== clientId) ||
                typeof p.age_thresholds?.['18'] !== 'boolean') throw fail();
            return p;
        }
    });
    const issue = adapter.issueChallenge.bind(adapter);
    adapter.issueChallenge = async uid => {
        const challenge = await issue(uid);
        const state = crypto.randomBytes(32).toString('base64url');
        const params = new URLSearchParams({
            client_id: clientId, redirect_uri: redirect, response_type:'id_token',
            scope:'openid', response_mode:'fragment', nonce: challenge.nonce, state,
            claims: JSON.stringify({age_thresholds:[18]})
        });
        return { ...challenge, state, authorizationUrl: issuer + '?' + params.toString() };
    };
    return adapter;
}
module.exports = { createAgeKeyUse };
