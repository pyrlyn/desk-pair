#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/// Tightly packed BGRA pixels, bytesPerRow == width * 4.
typedef void (^DPDecodedHandler)(NSData *bgra, int32_t width, int32_t height);

/// Decodes the Agent's H.264 Annex B access units with VideoToolbox.
@interface DPVideoDecoder : NSObject
- (instancetype)initWithHandler:(DPDecodedHandler)handler;
/// Returns NO when the frame cannot be decoded yet, e.g. no keyframe since the last reset.
- (BOOL)decode:(NSData *)annexB;
- (void)reset;
@end

/// Return YES to keep the event from reaching the Client's own UI.
typedef BOOL (^DPKeyHandler)(uint16_t keyCode, BOOL pressed, uint64_t flags);

/// Keyboard events for the remote Mac, taken before Compose sees them, with real macOS key codes.
@interface DPKeyboard : NSObject
+ (void)installHandler:(DPKeyHandler)handler;
+ (void)onResignActive:(void (^)(void))handler;
@end

NS_ASSUME_NONNULL_END
