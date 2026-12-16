#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/// One active display, in global point coordinates.
@interface DPDisplay : NSObject
@property (nonatomic, readonly) uint32_t displayID;
@property (nonatomic, readonly, copy) NSString *name;
@property (nonatomic, readonly) double originX;
@property (nonatomic, readonly) double originY;
@property (nonatomic, readonly) int32_t widthPoints;
@property (nonatomic, readonly) int32_t heightPoints;
@property (nonatomic, readonly) int32_t pixelWidth;
@property (nonatomic, readonly) int32_t pixelHeight;
@end

/// Status codes passed to DPStatusHandler.
typedef NS_ENUM(int32_t, DPStreamState) {
    DPStreamStateLive = 0,
    DPStreamStatePermissionDenied = 1,
    DPStreamStateInterrupted = 2,
    DPStreamStateDisplayRemoved = 3,
};

/// An H.264 access unit in Annex B form; keyframes carry SPS and PPS in front.
typedef void (^DPFrameHandler)(NSData *annexB, BOOL keyframe, int32_t width, int32_t height, int64_t micros);
typedef void (^DPStatusHandler)(DPStreamState state);

@interface DPMedia : NSObject
+ (NSArray<DPDisplay *> *)displays;
+ (BOOL)screenRecordingAllowed;
/// The first call shows the system prompt; later calls open the pane, where the user grants it.
+ (void)requestScreenRecording;
+ (BOOL)accessibilityAllowedPrompting:(BOOL)prompt;
/// Same as requestScreenRecording, for Accessibility.
+ (void)requestAccessibility;
@end

/// Captures one display with ScreenCaptureKit and encodes it with VideoToolbox.
@interface DPScreenStreamer : NSObject
- (instancetype)initWithDisplayID:(uint32_t)displayID
                        maxPixels:(int32_t)maxLongSide
                         onFrame:(DPFrameHandler)onFrame
                        onStatus:(DPStatusHandler)onStatus;
- (void)start;
- (void)stop;
/// The next encoded frame is a keyframe; used when a receiver joins or dropped frames.
- (void)requestKeyframe;
@end

/// Posts input with CGEvent and remembers what it holds, so everything can be released at once.
@interface DPInput : NSObject
- (void)moveToX:(double)x y:(double)y onDisplay:(uint32_t)displayID;
- (void)button:(int32_t)button pressed:(BOOL)pressed clicks:(int32_t)clicks x:(double)x y:(double)y onDisplay:(uint32_t)displayID;
- (void)scrollX:(double)dx y:(double)dy precise:(BOOL)precise;
- (void)key:(uint16_t)keyCode pressed:(BOOL)pressed flags:(uint64_t)flags;
- (void)releaseAll;
@end

NS_ASSUME_NONNULL_END
