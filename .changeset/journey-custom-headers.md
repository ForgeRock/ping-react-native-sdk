---
'@ping-identity/rn-journey': minor
---

feat(rn-journey): add `customHeaders` config option for custom HTTP headers on Journey requests (SDKS-5599)

`createJourneyClient({ customHeaders })` attaches custom HTTP headers to Journey start and continue requests. Headers are added through the native SDK's custom header module on both platforms, alongside the SDK's default Journey headers. Values must be static per client configuration; create a new client for per-login values.
