import type { AuthConfig } from "convex/server";

const audience = process.env.TELEGRAM_LOGIN_CLIENT_ID;
if (!audience || !/^[0-9]+$/.test(audience)) {
  throw new Error("Set TELEGRAM_LOGIN_CLIENT_ID to the numeric Client ID from BotFather.");
}

export default {
  providers: [{
    type: "customJwt",
    issuer: "https://oauth.telegram.org",
    applicationID: audience,
    // Convex rejects Telegram's mixed-algorithm JWKS. This is its public RS256 key (oidc-1).
    // Refresh from https://oauth.telegram.org/.well-known/jwks.json when Telegram rotates the key.
    jwks: "data:text/plain;charset=utf-8;base64,eyJrZXlzIjpbeyJraWQiOiJvaWRjLTEiLCJrdHkiOiJSU0EiLCJhbGciOiJSUzI1NiIsInVzZSI6InNpZyIsIm4iOiI1Um5lTHRzS3ZWY3hkdjZndTZneEVRdTMwQ3J1NU5pTVFuWTZTTnI5WnlaRlo0eWEtcGZITnVhWlhKNlFQRzBKU0Z3b3hlT2tFTzItZVpOX1JFVlBtNDQ4UHZqanNSMWVRZFo1UXBFa054bkl0RmNteGtISDkxdjVjZ2Y1Ml9FSTlCR08tTVQ2ZjF2YUJTZzN1V0hGbER4STdKMkFZeE52ZDFfTmYzVGtncnJSN2d5SkZUbUVJYWk1UmVmR25BMEtHTllEbFJJR1V6cnoyRjA1bjZnVGFIRlRfaUhMNVVIYXRUWkE0R0NpVVNqSU91d3F1NXBFNXVaZ2UyMFRGdjNjeFhNUWFGd194djFwZ1F0X1JxOGVvQ043VFMwUlEwempXS2lhZC1XMjg2QmNGZWN0WHNVbTAzcDVOcV9rWTRtZl83cnF3WF9COHl5X2JCcmV5S243UlEiLCJlIjoiQVFBQiJ9XX0=",
    algorithm: "RS256",
  }],
} satisfies AuthConfig;

