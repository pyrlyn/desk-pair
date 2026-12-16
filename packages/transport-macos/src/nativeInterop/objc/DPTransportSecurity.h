#pragma once

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef void *dp_transport_key_t;

typedef enum {
  DP_TRANSPORT_OK = 0,
  DP_TRANSPORT_ERR_PARAM = 1,
  DP_TRANSPORT_ERR_CRYPTO = 2,
  DP_TRANSPORT_ERR_OOM = 3,
} dp_transport_status_t;

typedef struct {
  uint8_t *data;
  size_t size;
} dp_transport_bytes_t;

/** Frees heap memory returned in [dp_transport_bytes_t] (not key material caches). */
void dp_transport_bytes_free(dp_transport_bytes_t *bytes);

void dp_transport_key_release(dp_transport_key_t key);

dp_transport_status_t dp_transport_generate_p256_keypair(
    dp_transport_bytes_t *out_private_external,
    dp_transport_bytes_t *out_public_external);

/** Returns NULL when import fails; caller must call dp_transport_key_release on success. */
dp_transport_key_t dp_transport_import_private_p256(const uint8_t *data, size_t size);

/** Returns NULL when import fails; caller must call dp_transport_key_release on success. */
dp_transport_key_t dp_transport_import_public_p256(const uint8_t *data, size_t size);

dp_transport_status_t dp_transport_export_key(
    dp_transport_key_t key,
    dp_transport_bytes_t *out_external);

dp_transport_status_t dp_transport_sign(
    dp_transport_key_t private_key,
    const uint8_t *message,
    size_t message_size,
    dp_transport_bytes_t *out_signature);

/** Returns DP_TRANSPORT_OK when the signature is valid, DP_TRANSPORT_ERR_CRYPTO when it is not. */
dp_transport_status_t dp_transport_verify(
    dp_transport_key_t public_key,
    const uint8_t *message,
    size_t message_size,
    const uint8_t *signature,
    size_t signature_size);

dp_transport_status_t dp_transport_ecdh(
    dp_transport_key_t private_key,
    dp_transport_key_t public_key,
    dp_transport_bytes_t *out_shared_secret);

#ifdef __cplusplus
}
#endif