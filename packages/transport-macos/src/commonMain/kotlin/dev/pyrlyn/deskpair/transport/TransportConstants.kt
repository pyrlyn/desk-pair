package dev.pyrlyn.deskpair.transport

/** Bonjour type the Agent publishes and the Client browses. */
public const val BONJOUR_SERVICE_TYPE: String = "_deskpair._tcp"

/** Transport handshake version carried in the first byte of each hello. */
public const val TRANSPORT_HANDSHAKE_VERSION: Int = 1

/** Service TXT key for a forward-compatible client hint. */
public const val TXT_VERSION_KEY: String = "ver"

/** Service TXT value for the current handshake / framing rules. */
public const val TXT_VERSION_VALUE: String = "1"

/** Largest transport frame: one whole session frame, so a full-size video frame fits. */
public const val MAX_TRANSPORT_FRAME_BYTES: Int = dev.pyrlyn.deskpair.protocol.Bounds.MAX_FRAME_BYTES + 16

/** P-256 uncompressed point size (0x04 || X || Y). */
public const val P256_UNCOMPRESSED_PUBLIC_KEY_BYTES: Int = 65

/** AES-GCM nonce length for encrypted transport frames. */
public const val AES_GCM_NONCE_BYTES: Int = 12

/** AES-256 key length after ECDH + HKDF-style expand. */
public const val SESSION_KEY_BYTES: Int = 32

/** Prefix for trust-store and UI keys when the user types a host and port. */
public const val MANUAL_TARGET_PREFIX: String = "manual:"

/** Default TCP listen port when the host does not pin one (loopback and single-machine tests). */
public const val DEFAULT_LISTEN_PORT: Int = 9847