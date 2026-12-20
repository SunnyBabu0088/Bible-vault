const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const CANONICAL_PACKAGE_NAME = 'com.biblevault.app';

/**
 * Google Play Developer API (AndroidPublisher v3) Subscription Verifier
 * 
 * Supports real server-to-server subscription verification with Google Play.
 * Uses native Node.js crypto and fetch without external npm dependencies.
 */
class GooglePlayBillingService {
    constructor() {
        this.serviceAccount = null;
        this.cachedAccessToken = null;
        this.tokenExpiry = 0;
        this.isConfigured = false;
        this.expectedPackageName = CANONICAL_PACKAGE_NAME;

        this.initCredentials();
    }

    initCredentials() {
        try {
            const rawKey = process.env.GOOGLE_PLAY_SERVICE_ACCOUNT_KEY || process.env.GOOGLE_APPLICATION_CREDENTIALS;
            if (!rawKey) {
                this.isConfigured = false;
                return;
            }

            // Check if rawKey is a JSON file path
            if (rawKey.endsWith('.json')) {
                const resolvedPath = path.isAbsolute(rawKey) ? rawKey : path.resolve(__dirname, '..', rawKey);
                if (fs.existsSync(resolvedPath)) {
                    const content = fs.readFileSync(resolvedPath, 'utf8');
                    this.serviceAccount = JSON.parse(content);
                    this.isConfigured = Boolean(this.serviceAccount.client_email && this.serviceAccount.private_key);
                } else {
                    console.warn(`[GooglePlayBilling] Specified service account file not found: ${resolvedPath}`);
                }
            } else if (rawKey.trim().startsWith('{')) {
                // Inline JSON string
                this.serviceAccount = JSON.parse(rawKey);
                this.isConfigured = Boolean(this.serviceAccount.client_email && this.serviceAccount.private_key);
            }
        } catch (e) {
            console.error(`[GooglePlayBilling] Failed to load Google Play credentials: ${e.message}`);
            this.isConfigured = false;
        }

        if (this.isConfigured) {
            console.log(`[GooglePlayBilling] Loaded service account for: ${this.serviceAccount.client_email}`);
        } else {
            console.log('[GooglePlayBilling] Status: Service Account key not found. Real Google Play Developer API calls require GOOGLE_PLAY_SERVICE_ACCOUNT_KEY.');
        }
    }

    /**
     * Obtains OAuth 2.0 access token via Google Service Account JWT assertion.
     */
    async getAccessToken() {
        if (!this.isConfigured) {
            throw new Error('MISSING_GOOGLE_PLAY_SERVICE_ACCOUNT');
        }

        const now = Math.floor(Date.now() / 1000);
        if (this.cachedAccessToken && this.tokenExpiry > now + 60) {
            return this.cachedAccessToken;
        }

        const header = {
            alg: 'RS256',
            typ: 'JWT'
        };

        const claimSet = {
            iss: this.serviceAccount.client_email,
            scope: 'https://www.googleapis.com/auth/androidpublisher',
            aud: 'https://oauth2.googleapis.com/token',
            exp: now + 3600,
            iat: now
        };

        const encodedHeader = Buffer.from(JSON.stringify(header)).toString('base64url');
        const encodedClaim = Buffer.from(JSON.stringify(claimSet)).toString('base64url');
        const unsignedToken = `${encodedHeader}.${encodedClaim}`;

        const signer = crypto.createSign('RSA-SHA256');
        signer.update(unsignedToken);
        signer.end();

        const signature = signer.sign(this.serviceAccount.private_key, 'base64url');
        const signedJwt = `${unsignedToken}.${signature}`;

        const tokenResponse = await fetch('https://oauth2.googleapis.com/token', {
            method: 'POST',
            headers: {
                'Content-Type': 'application/x-www-form-urlencoded'
            },
            body: new URLSearchParams({
                grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer',
                assertion: signedJwt
            })
        });

        if (!tokenResponse.ok) {
            const errBody = await tokenResponse.text();
            throw new Error(`Google OAuth token exchange failed: HTTP ${tokenResponse.status} - ${errBody}`);
        }

        const tokenData = await tokenResponse.json();
        this.cachedAccessToken = tokenData.access_token;
        this.tokenExpiry = now + (tokenData.expires_in || 3600);

        return this.cachedAccessToken;
    }

    /**
     * Queries Google Play Developer API (purchases.subscriptionsv2.get)
     * Docs: https://developers.google.com/android-publisher/api-ref/rest/v3/purchases.subscriptionsv2/get
     */
    async verifySubscriptionV2(packageName, purchaseToken) {
        if (!this.isConfigured) {
            return {
                isConfigured: false,
                verified: false,
                isPro: false,
                errorCode: 'BILLING_VERIFICATION_UNAVAILABLE',
                missingInfrastructure: 'GOOGLE_PLAY_SERVICE_ACCOUNT_KEY',
                packageName: this.expectedPackageName,
                message: 'Google Play billing verification is currently unavailable because GOOGLE_PLAY_SERVICE_ACCOUNT_KEY is not configured on the server.'
            };
        }

        const resolvedPackage = (packageName || this.expectedPackageName).trim();
        if (resolvedPackage !== this.expectedPackageName) {
            return {
                isConfigured: true,
                verified: false,
                isPro: false,
                errorCode: 'PACKAGE_MISMATCH',
                message: `Package name mismatch. Expected '${this.expectedPackageName}', received '${resolvedPackage}'.`
            };
        }

        try {
            const accessToken = await this.getAccessToken();
            const url = `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/${encodeURIComponent(this.expectedPackageName)}/purchases/subscriptionsv2/tokens/${encodeURIComponent(purchaseToken)}`;

            const response = await fetch(url, {
                method: 'GET',
                headers: {
                    'Authorization': `Bearer ${accessToken}`,
                    'Accept': 'application/json'
                }
            });

            if (!response.ok) {
                const errText = await response.text();
                return {
                    isConfigured: true,
                    verified: false,
                    isPro: false,
                    httpStatus: response.status,
                    error: errText,
                    message: `Google Play Developer API returned error: HTTP ${response.status}`
                };
            }

            const data = await response.json();
            
            // subscriptionState definitions:
            // 1: SUBSCRIPTION_STATE_PENDING
            // 2: SUBSCRIPTION_STATE_ACTIVE
            // 3: SUBSCRIPTION_STATE_PAUSED
            // 4: SUBSCRIPTION_STATE_IN_GRACE_PERIOD
            // 5: SUBSCRIPTION_STATE_ON_HOLD
            // 6: SUBSCRIPTION_STATE_CANCELED
            // 7: SUBSCRIPTION_STATE_EXPIRED
            const subState = data.subscriptionState;
            const lineItem = data.lineItems?.[0];
            const productId = lineItem?.productId;
            const expiryTimeMillis = lineItem?.expiryTime ? new Date(lineItem.expiryTime).getTime() : null;

            const isActive = subState === 'SUBSCRIPTION_STATE_ACTIVE' || subState === 2;
            const isGracePeriod = subState === 'SUBSCRIPTION_STATE_IN_GRACE_PERIOD' || subState === 4;
            const isAccountHold = subState === 'SUBSCRIPTION_STATE_ON_HOLD' || subState === 5;
            const isCanceled = subState === 'SUBSCRIPTION_STATE_CANCELED' || subState === 6;
            const isExpired = subState === 'SUBSCRIPTION_STATE_EXPIRED' || subState === 7;
            const autoRenewing = typeof lineItem?.autoRenewingPlan?.autoRenewEnabled === 'boolean'
                ? lineItem.autoRenewingPlan.autoRenewEnabled
                : !isCanceled && !isExpired;
            const hasUnexpiredTerm = Boolean(expiryTimeMillis && expiryTimeMillis > Date.now());

            // Active, in grace period before expiry, or canceled but still within paid billing period retain Pro access
            const isEntitledToPro =
                isActive ||
                (isGracePeriod && hasUnexpiredTerm) ||
                (isCanceled && hasUnexpiredTerm);

            return {
                isConfigured: true,
                verified: true,
                isPro: isEntitledToPro,
                productId,
                subscriptionState: subState,
                autoRenewing,
                isGracePeriod,
                isAccountHold,
                isCanceled,
                isExpired,
                expiryTimeMillis,
                acknowledgementState: data.acknowledgementState,
                rawGoogleData: data
            };
        } catch (e) {
            console.error(`[GooglePlayBilling] Error querying AndroidPublisher API: ${e.message}`);
            return {
                isConfigured: true,
                verified: false,
                isPro: false,
                error: e.message
            };
        }
    }
}

module.exports = new GooglePlayBillingService();
