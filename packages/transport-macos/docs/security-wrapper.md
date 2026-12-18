---
title: DPTransportSecurity (Security.framework bridge)
tags:
  - desk-pair
  - reference
---

# `DPTransportSecurity` (Security.framework bridge)

Kotlin/Native cannot pass Objective-C `NSDictionary` literals into `SecKeyCreateRandomKey` / `SecKeyCreateWithData` without a runtime `ClassCastException`. T3 therefore ships a **first-party** static library (`libdptransportsecurity.a`) built from `src/nativeInterop/objc/DPTransportSecurity.m` (ARC) and exposes a **C ABI** to Kotlin through cinterop (`deskpair.security`).

## API (C)

- **`dp_transport_key_t`**: opaque `void *`; wrap per install; released with `dp_transport_key_release` (`CFRelease` on `SecKeyRef`, `free` on wrapper). Never log bytes.
- **`dp_transport_bytes_t`**: heap `{ data, size }` from the library; must be freed with `dp_transport_bytes_free` (zeroes buffer, then `free`). Used for external key blobs and signatures.
- **`dp_transport_generate_p256_keypair`**: random P-256 pair via `SecKeyCreateRandomKey`; exports Apple external representation for private and public material.
- **`dp_transport_import_{private,public}_p256`**: `SecKeyCreateWithData` or `NULL` on failure (Kotlin maps to `SecurityFailure`).
- **`dp_transport_sign` / `dp_transport_verify`**: ECDSA over message with `kSecKeyAlgorithmECDSASignatureMessageX962SHA256`; verify returns `DP_TRANSPORT_OK` (valid) or `DP_TRANSPORT_ERR_CRYPTO` (invalid), never key material in errors.
- **`dp_transport_ecdh`**: `SecKeyCopyKeyExchangeResult` (`ECDHKeyExchangeStandard`).

Status codes: `OK`, `ERR_PARAM`, `ERR_CRYPTO`, `ERR_OOM`. Kotlin surfaces these as `SecurityFailure` without attaching payloads.

## Kotlin surface

`DeskPairSecurity` + `SecurityTransportCrypto` in `CryptoMac.kt` own all crypto for transport. Callers use `NativeSecurityKey` (`AutoCloseable`) so keys are released after sign/verify/ECDH.

## Limitations

- macOS / Security.framework only (no Keychain persistence in T3).
- Public keys use Apple **external representation** bytes on the wire; peer id remains SHA-256 of those bytes (must stay consistent with handshake codec).
- No RSA/Ed25519; no custom trust policies beyond transport handshake + session trust store.
- Static lib must be linked into every native binary that uses `transport-macos` (see `packages/transport-macos/build.gradle.kts` and `apps/client-macos/build.gradle.kts`).