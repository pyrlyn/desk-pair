#import "DPTransportSecurity.h"

#import <Foundation/Foundation.h>
#import <CoreFoundation/CoreFoundation.h>
#import <Security/Security.h>
#import <stdlib.h>
#import <string.h>

struct dp_transport_key_impl {
  SecKeyRef ref;
};

static dp_transport_status_t copy_cfdata_to_bytes(CFDataRef data, dp_transport_bytes_t *out) {
  if (data == NULL || out == NULL) {
    return DP_TRANSPORT_ERR_PARAM;
  }
  CFIndex len = CFDataGetLength(data);
  if (len < 0) {
    return DP_TRANSPORT_ERR_CRYPTO;
  }
  uint8_t *buf = malloc((size_t)len);
  if (buf == NULL) {
    return DP_TRANSPORT_ERR_OOM;
  }
  if (len > 0) {
    memcpy(buf, CFDataGetBytePtr(data), (size_t)len);
  }
  out->data = buf;
  out->size = (size_t)len;
  return DP_TRANSPORT_OK;
}

static CFDictionaryRef p256_generate_attributes(void) {
  return (__bridge_retained CFDictionaryRef) @{
    (__bridge id)kSecAttrKeyType : (__bridge id)kSecAttrKeyTypeECSECPrimeRandom,
    (__bridge id)kSecAttrKeySizeInBits : @256,
  };
}

static CFDictionaryRef p256_class_attributes(CFStringRef key_class) {
  return (__bridge_retained CFDictionaryRef) @{
    (__bridge id)kSecAttrKeyType : (__bridge id)kSecAttrKeyTypeECSECPrimeRandom,
    (__bridge id)kSecAttrKeyClass : (__bridge id)key_class,
  };
}

void dp_transport_bytes_free(dp_transport_bytes_t *bytes) {
  if (bytes == NULL) {
    return;
  }
  if (bytes->data != NULL) {
    memset(bytes->data, 0, bytes->size);
    free(bytes->data);
    bytes->data = NULL;
    bytes->size = 0;
  }
}

void dp_transport_key_release(dp_transport_key_t key) {
  struct dp_transport_key_impl *wrapper = (struct dp_transport_key_impl *)key;
  if (wrapper == NULL) {
    return;
  }
  if (wrapper->ref != NULL) {
    CFRelease(wrapper->ref);
    wrapper->ref = NULL;
  }
  free(wrapper);
}

dp_transport_status_t dp_transport_generate_p256_keypair(
    dp_transport_bytes_t *out_private_external,
    dp_transport_bytes_t *out_public_external) {
  if (out_private_external == NULL || out_public_external == NULL) {
    return DP_TRANSPORT_ERR_PARAM;
  }
  memset(out_private_external, 0, sizeof(*out_private_external));
  memset(out_public_external, 0, sizeof(*out_public_external));

  CFErrorRef error = NULL;
  CFDictionaryRef attrs = p256_generate_attributes();
  SecKeyRef private_key = SecKeyCreateRandomKey(attrs, &error);
  CFRelease(attrs);
  if (private_key == NULL) {
    if (error != NULL) {
      CFRelease(error);
    }
    return DP_TRANSPORT_ERR_CRYPTO;
  }

  SecKeyRef public_key = SecKeyCopyPublicKey(private_key);
  if (public_key == NULL) {
    CFRelease(private_key);
    return DP_TRANSPORT_ERR_CRYPTO;
  }

  CFDataRef priv_data = SecKeyCopyExternalRepresentation(private_key, &error);
  CFDataRef pub_data = SecKeyCopyExternalRepresentation(public_key, &error);
  CFRelease(private_key);
  CFRelease(public_key);

  if (priv_data == NULL || pub_data == NULL) {
    if (priv_data != NULL) {
      CFRelease(priv_data);
    }
    if (pub_data != NULL) {
      CFRelease(pub_data);
    }
    if (error != NULL) {
      CFRelease(error);
    }
    return DP_TRANSPORT_ERR_CRYPTO;
  }

  dp_transport_status_t st = copy_cfdata_to_bytes(priv_data, out_private_external);
  CFRelease(priv_data);
  if (st != DP_TRANSPORT_OK) {
    dp_transport_bytes_free(out_private_external);
    CFRelease(pub_data);
    return st;
  }
  st = copy_cfdata_to_bytes(pub_data, out_public_external);
  CFRelease(pub_data);
  if (st != DP_TRANSPORT_OK) {
    dp_transport_bytes_free(out_private_external);
    dp_transport_bytes_free(out_public_external);
    return st;
  }
  return DP_TRANSPORT_OK;
}

static dp_transport_status_t import_key(
    const uint8_t *data,
    size_t size,
    CFStringRef key_class,
    struct dp_transport_key_impl **out_key) {
  if (data == NULL || size == 0 || out_key == NULL) {
    return DP_TRANSPORT_ERR_PARAM;
  }
  CFDataRef cf_data = CFDataCreate(kCFAllocatorDefault, data, (CFIndex)size);
  if (cf_data == NULL) {
    return DP_TRANSPORT_ERR_OOM;
  }
  CFDictionaryRef attrs = p256_class_attributes(key_class);
  CFErrorRef error = NULL;
  SecKeyRef sec_key = SecKeyCreateWithData(cf_data, attrs, &error);
  CFRelease(cf_data);
  CFRelease(attrs);
  if (sec_key == NULL) {
    if (error != NULL) {
      CFRelease(error);
    }
    return DP_TRANSPORT_ERR_CRYPTO;
  }
  struct dp_transport_key_impl *wrapper = calloc(1, sizeof(struct dp_transport_key_impl));
  if (wrapper == NULL) {
    CFRelease(sec_key);
    return DP_TRANSPORT_ERR_OOM;
  }
  wrapper->ref = sec_key;
  *out_key = wrapper;
  return DP_TRANSPORT_OK;
}

dp_transport_key_t dp_transport_import_private_p256(const uint8_t *data, size_t size) {
  struct dp_transport_key_impl *key = NULL;
  if (import_key(data, size, kSecAttrKeyClassPrivate, &key) != DP_TRANSPORT_OK) {
    return NULL;
  }
  return key;
}

dp_transport_key_t dp_transport_import_public_p256(const uint8_t *data, size_t size) {
  struct dp_transport_key_impl *key = NULL;
  if (import_key(data, size, kSecAttrKeyClassPublic, &key) != DP_TRANSPORT_OK) {
    return NULL;
  }
  return key;
}

dp_transport_status_t dp_transport_export_key(
    dp_transport_key_t key,
    dp_transport_bytes_t *out_external) {
  const struct dp_transport_key_impl *wrapper = (const struct dp_transport_key_impl *)key;
  if (wrapper == NULL || wrapper->ref == NULL || out_external == NULL) {
    return DP_TRANSPORT_ERR_PARAM;
  }
  CFErrorRef error = NULL;
  CFDataRef data = SecKeyCopyExternalRepresentation(wrapper->ref, &error);
  if (data == NULL) {
    if (error != NULL) {
      CFRelease(error);
    }
    return DP_TRANSPORT_ERR_CRYPTO;
  }
  dp_transport_status_t st = copy_cfdata_to_bytes(data, out_external);
  CFRelease(data);
  return st;
}

dp_transport_status_t dp_transport_sign(
    dp_transport_key_t private_key,
    const uint8_t *message,
    size_t message_size,
    dp_transport_bytes_t *out_signature) {
  const struct dp_transport_key_impl *private_key_wrapper = (const struct dp_transport_key_impl *)private_key;
  if (private_key_wrapper == NULL || private_key_wrapper->ref == NULL || message == NULL ||
      message_size == 0 ||
      out_signature == NULL) {
    return DP_TRANSPORT_ERR_PARAM;
  }
  CFDataRef msg = CFDataCreate(kCFAllocatorDefault, message, (CFIndex)message_size);
  if (msg == NULL) {
    return DP_TRANSPORT_ERR_OOM;
  }
  CFErrorRef error = NULL;
  CFDataRef sig = SecKeyCreateSignature(
      private_key_wrapper->ref, kSecKeyAlgorithmECDSASignatureMessageX962SHA256, msg, &error);
  CFRelease(msg);
  if (sig == NULL) {
    if (error != NULL) {
      CFRelease(error);
    }
    return DP_TRANSPORT_ERR_CRYPTO;
  }
  dp_transport_status_t st = copy_cfdata_to_bytes(sig, out_signature);
  CFRelease(sig);
  return st;
}

dp_transport_status_t dp_transport_verify(
    dp_transport_key_t public_key,
    const uint8_t *message,
    size_t message_size,
    const uint8_t *signature,
    size_t signature_size) {
  const struct dp_transport_key_impl *public_key_wrapper = (const struct dp_transport_key_impl *)public_key;
  if (public_key_wrapper == NULL || public_key_wrapper->ref == NULL || message == NULL ||
      message_size == 0 || signature == NULL || signature_size == 0) {
    return DP_TRANSPORT_ERR_PARAM;
  }
  CFDataRef msg = CFDataCreate(kCFAllocatorDefault, message, (CFIndex)message_size);
  CFDataRef sig = CFDataCreate(kCFAllocatorDefault, signature, (CFIndex)signature_size);
  if (msg == NULL || sig == NULL) {
    if (msg != NULL) {
      CFRelease(msg);
    }
    if (sig != NULL) {
      CFRelease(sig);
    }
    return DP_TRANSPORT_ERR_OOM;
  }
  CFErrorRef error = NULL;
  Boolean ok = SecKeyVerifySignature(
      public_key_wrapper->ref, kSecKeyAlgorithmECDSASignatureMessageX962SHA256, msg, sig, &error);
  CFRelease(msg);
  CFRelease(sig);
  if (error != NULL) {
    CFRelease(error);
  }
  return ok ? DP_TRANSPORT_OK : DP_TRANSPORT_ERR_CRYPTO;
}

dp_transport_status_t dp_transport_ecdh(
    dp_transport_key_t private_key,
    dp_transport_key_t public_key,
    dp_transport_bytes_t *out_shared_secret) {
  const struct dp_transport_key_impl *private_key_wrapper = (const struct dp_transport_key_impl *)private_key;
  const struct dp_transport_key_impl *public_key_wrapper = (const struct dp_transport_key_impl *)public_key;
  if (private_key_wrapper == NULL || private_key_wrapper->ref == NULL || public_key_wrapper == NULL ||
      public_key_wrapper->ref == NULL ||
      out_shared_secret == NULL) {
    return DP_TRANSPORT_ERR_PARAM;
  }
  CFErrorRef error = NULL;
  CFDataRef secret = SecKeyCopyKeyExchangeResult(
      private_key_wrapper->ref, kSecKeyAlgorithmECDHKeyExchangeStandard, public_key_wrapper->ref,
      (__bridge CFDictionaryRef) @{}, &error);
  if (secret == NULL) {
    if (error != NULL) {
      CFRelease(error);
    }
    return DP_TRANSPORT_ERR_CRYPTO;
  }
  dp_transport_status_t st = copy_cfdata_to_bytes(secret, out_shared_secret);
  CFRelease(secret);
  return st;
}