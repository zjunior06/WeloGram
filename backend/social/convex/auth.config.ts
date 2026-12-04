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
    jwks: "https://oauth.telegram.org/.well-known/jwks.json",
    algorithm: "RS256",
  }],
} satisfies AuthConfig;
