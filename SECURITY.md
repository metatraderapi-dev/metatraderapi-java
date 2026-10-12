# Security policy

Report a vulnerability in this SDK or in MetaTrader API privately to **support@metatraderapi.net**. Please do not open a public issue for security problems.

Include the SDK version, a description, and steps to reproduce. Real people read support@metatraderapi.net 7 days a week; the first response usually comes within a few hours. We tell you when a fix is released.

Supported versions: security fixes go into the latest 1.x release.

## Handling keys

- API keys (`mt5api_...`) and management keys (`mt5mgmt_...`) are secrets. Load them from the environment or a secret store; never commit them.
- The SDK sends keys only in request headers (`x-api-key`, `Authorization: Bearer`), never in URLs, and never logs them.
- For anything that runs on a user's device, issue a key with `readOnly: true` and `accountScoped: true` (`ProvisioningClient.createKey`).
- Do not run with `-Djdk.httpclient.HttpClient.log=headers` (or `all`) in production: that JDK switch prints request headers, including `x-api-key`, for the WebSocket handshake. The SDK itself never logs.
- A key with whitespace or a line break is rejected locally with a masked key in the message.
- The SDK has no telemetry and contacts no host except the base URL you configure (default `https://api.metatraderapi.net`).
