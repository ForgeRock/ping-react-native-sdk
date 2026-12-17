---
'@ping-identity/rn-binding': minor
'@ping-identity/rn-core': patch
'@ping-identity/rn-fido': patch
---

feat(rn-binding): expose `BindingError.clientError`, clear stale Android callback errors between ceremonies, reject reserved custom claims before native signing, and share native client-error extraction with rn-core and rn-fido (SDKS-5530)
