#import "DPAgentMedia.h"
#import <AppKit/AppKit.h>
#import <ApplicationServices/ApplicationServices.h>
#import <CoreMedia/CoreMedia.h>
#import <ScreenCaptureKit/ScreenCaptureKit.h>
#import <VideoToolbox/VideoToolbox.h>

@interface DPDisplay ()
@property (nonatomic, readwrite) uint32_t displayID;
@property (nonatomic, readwrite, copy) NSString *name;
@property (nonatomic, readwrite) double originX;
@property (nonatomic, readwrite) double originY;
@property (nonatomic, readwrite) int32_t widthPoints;
@property (nonatomic, readwrite) int32_t heightPoints;
@property (nonatomic, readwrite) int32_t pixelWidth;
@property (nonatomic, readwrite) int32_t pixelHeight;
@end

@implementation DPDisplay
@end

@implementation DPMedia

+ (NSArray<DPDisplay *> *)displays {
    CGDirectDisplayID ids[16];
    uint32_t count = 0;
    if (CGGetActiveDisplayList(16, ids, &count) != kCGErrorSuccess) return @[];
    NSMutableArray *out = [NSMutableArray array];
    for (uint32_t i = 0; i < count; i++) {
        DPDisplay *d = [DPDisplay new];
        CGRect b = CGDisplayBounds(ids[i]);
        d.displayID = ids[i];
        d.originX = b.origin.x;
        d.originY = b.origin.y;
        d.widthPoints = (int32_t)b.size.width;
        d.heightPoints = (int32_t)b.size.height;
        CGDisplayModeRef mode = CGDisplayCopyDisplayMode(ids[i]);
        d.pixelWidth = mode ? (int32_t)CGDisplayModeGetPixelWidth(mode) : d.widthPoints;
        d.pixelHeight = mode ? (int32_t)CGDisplayModeGetPixelHeight(mode) : d.heightPoints;
        if (mode) CGDisplayModeRelease(mode);
        d.name = [NSString stringWithFormat:@"Display %u", i + 1];
        for (NSScreen *s in NSScreen.screens) {
            if ([s.deviceDescription[@"NSScreenNumber"] unsignedIntValue] == ids[i]) d.name = s.localizedName;
        }
        [out addObject:d];
    }
    return out;
}

+ (BOOL)screenRecordingAllowed {
    return CGPreflightScreenCaptureAccess();
}

// macOS shows each permission prompt only once per app, so later requests open the pane instead.
static void DPOpenPrivacyPane(NSString *anchor) {
    NSString *url = [@"x-apple.systempreferences:com.apple.preference.security?" stringByAppendingString:anchor];
    [[NSWorkspace sharedWorkspace] openURL:[NSURL URLWithString:url]];
}

+ (void)requestScreenRecording {
    static BOOL prompted;
    if (prompted) DPOpenPrivacyPane(@"Privacy_ScreenCapture");
    else CGRequestScreenCaptureAccess();
    prompted = YES;
}

+ (BOOL)accessibilityAllowedPrompting:(BOOL)prompt {
    NSDictionary *options = @{(__bridge NSString *)kAXTrustedCheckOptionPrompt: @(prompt)};
    return AXIsProcessTrustedWithOptions((__bridge CFDictionaryRef)options);
}

+ (void)requestAccessibility {
    static BOOL prompted;
    if (prompted) DPOpenPrivacyPane(@"Privacy_Accessibility");
    else [self accessibilityAllowedPrompting:YES];
    prompted = YES;
}

@end

@interface DPScreenStreamer () <SCStreamOutput, SCStreamDelegate>
@end

@implementation DPScreenStreamer {
    uint32_t _displayID;
    int32_t _maxLongSide;
    DPFrameHandler _onFrame;
    DPStatusHandler _onStatus;
    dispatch_queue_t _queue;
    SCStream *_stream;
    VTCompressionSessionRef _session;
    int32_t _width;
    int32_t _height;
    BOOL _forceKeyframe;
    BOOL _announcedLive;
    BOOL _stopped;
}

static void DPCompressed(void *refcon, void *frameRefcon, OSStatus status, VTEncodeInfoFlags flags, CMSampleBufferRef sample);

- (instancetype)initWithDisplayID:(uint32_t)displayID
                        maxPixels:(int32_t)maxLongSide
                         onFrame:(DPFrameHandler)onFrame
                        onStatus:(DPStatusHandler)onStatus {
    if ((self = [super init])) {
        _displayID = displayID;
        _maxLongSide = maxLongSide;
        _onFrame = [onFrame copy];
        _onStatus = [onStatus copy];
        _queue = dispatch_queue_create("dev.pyrlyn.deskpair.capture", DISPATCH_QUEUE_SERIAL);
        _forceKeyframe = YES;
    }
    return self;
}

- (void)start {
    __weak DPScreenStreamer *weakSelf = self;
    [SCShareableContent getShareableContentExcludingDesktopWindows:NO
                                               onScreenWindowsOnly:YES
                                                 completionHandler:^(SCShareableContent *content, NSError *error) {
        DPScreenStreamer *strongSelf = weakSelf;
        if (strongSelf) [strongSelf startWithContent:content error:error];
    }];
}

- (void)startWithContent:(SCShareableContent *)content error:(NSError *)error {
    dispatch_async(_queue, ^{
        if (self->_stopped) return;
        if (error || !content) {
            self->_onStatus(DPStreamStatePermissionDenied);
            return;
        }
        SCDisplay *display = nil;
        for (SCDisplay *d in content.displays) {
            if (d.displayID == self->_displayID) display = d;
        }
        if (!display) {
            self->_onStatus(DPStreamStateDisplayRemoved);
            return;
        }
        DPDisplay *info = nil;
        for (DPDisplay *d in [DPMedia displays]) {
            if (d.displayID == self->_displayID) info = d;
        }
        double w = info ? info.pixelWidth : display.width;
        double h = info ? info.pixelHeight : display.height;
        double scale = MIN(1.0, self->_maxLongSide / MAX(w, h));
        // The encoder needs even sizes.
        self->_width = ((int32_t)(w * scale)) & ~1;
        self->_height = ((int32_t)(h * scale)) & ~1;

        SCContentFilter *filter = [[SCContentFilter alloc] initWithDisplay:display excludingWindows:@[]];
        SCStreamConfiguration *config = [SCStreamConfiguration new];
        config.width = self->_width;
        config.height = self->_height;
        config.minimumFrameInterval = CMTimeMake(1, 30);
        config.pixelFormat = kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange;
        config.showsCursor = YES;
        config.queueDepth = 5;
        self->_stream = [[SCStream alloc] initWithFilter:filter configuration:config delegate:self];
        NSError *addError = nil;
        if (![self->_stream addStreamOutput:self type:SCStreamOutputTypeScreen sampleHandlerQueue:self->_queue error:&addError]) {
            self->_onStatus(DPStreamStateInterrupted);
            return;
        }
        [self->_stream startCaptureWithCompletionHandler:^(NSError *startError) {
            if (startError) {
                BOOL denied = startError.code == SCStreamErrorUserDeclined;
                self->_onStatus(denied ? DPStreamStatePermissionDenied : DPStreamStateInterrupted);
            }
        }];
    });
}

- (void)stop {
    dispatch_sync(_queue, ^{
        self->_stopped = YES;
        [self->_stream stopCaptureWithCompletionHandler:nil];
        self->_stream = nil;
        if (self->_session) {
            VTCompressionSessionCompleteFrames(self->_session, kCMTimeInvalid);
            VTCompressionSessionInvalidate(self->_session);
            CFRelease(self->_session);
            self->_session = NULL;
        }
    });
}

- (void)requestKeyframe {
    dispatch_async(_queue, ^{ self->_forceKeyframe = YES; });
}

- (BOOL)ensureSession {
    if (_session) return YES;
    OSStatus s = VTCompressionSessionCreate(kCFAllocatorDefault, _width, _height, kCMVideoCodecType_H264, NULL, NULL, NULL,
                                            DPCompressed, (__bridge void *)self, &_session);
    if (s != noErr) return NO;
    VTSessionSetProperty(_session, kVTCompressionPropertyKey_RealTime, kCFBooleanTrue);
    VTSessionSetProperty(_session, kVTCompressionPropertyKey_ProfileLevel, kVTProfileLevel_H264_Main_AutoLevel);
    // No B-frames: every frame can be shown as soon as it is decoded.
    VTSessionSetProperty(_session, kVTCompressionPropertyKey_AllowFrameReordering, kCFBooleanFalse);
    VTSessionSetProperty(_session, kVTCompressionPropertyKey_MaxKeyFrameInterval, (__bridge CFNumberRef)@240);
    VTSessionSetProperty(_session, kVTCompressionPropertyKey_ExpectedFrameRate, (__bridge CFNumberRef)@30);
    VTSessionSetProperty(_session, kVTCompressionPropertyKey_AverageBitRate, (__bridge CFNumberRef)@(8000000));
    VTCompressionSessionPrepareToEncodeFrames(_session);
    return YES;
}

- (void)stream:(SCStream *)stream didOutputSampleBuffer:(CMSampleBufferRef)sample ofType:(SCStreamOutputType)type {
    if (type != SCStreamOutputTypeScreen || _stopped) return;
    CFArrayRef attachments = CMSampleBufferGetSampleAttachmentsArray(sample, false);
    if (!attachments || CFArrayGetCount(attachments) == 0) return;
    NSDictionary *info = (__bridge NSDictionary *)CFArrayGetValueAtIndex(attachments, 0);
    // Idle and blank callbacks carry no new pixels.
    if ([info[SCStreamFrameInfoStatus] integerValue] != SCFrameStatusComplete) return;
    CVImageBufferRef pixels = CMSampleBufferGetImageBuffer(sample);
    if (!pixels || ![self ensureSession]) return;
    NSDictionary *options = nil;
    if (_forceKeyframe) {
        options = @{(__bridge NSString *)kVTEncodeFrameOptionKey_ForceKeyFrame: @YES};
        _forceKeyframe = NO;
    }
    VTCompressionSessionEncodeFrame(_session, pixels, CMSampleBufferGetPresentationTimeStamp(sample), kCMTimeInvalid,
                                    (__bridge CFDictionaryRef)options, NULL, NULL);
    if (!_announcedLive) {
        _announcedLive = YES;
        _onStatus(DPStreamStateLive);
    }
}

- (void)stream:(SCStream *)stream didStopWithError:(NSError *)error {
    if (!_stopped) _onStatus(DPStreamStateInterrupted);
}

- (void)deliver:(NSData *)data keyframe:(BOOL)keyframe micros:(int64_t)micros {
    if (!_stopped) _onFrame(data, keyframe, _width, _height, micros);
}

static void DPCompressed(void *refcon, void *frameRefcon, OSStatus status, VTEncodeInfoFlags flags, CMSampleBufferRef sample) {
    if (status != noErr || !sample || !CMSampleBufferDataIsReady(sample)) return;
    DPScreenStreamer *streamer = (__bridge DPScreenStreamer *)refcon;
    BOOL keyframe = YES;
    CFArrayRef attachments = CMSampleBufferGetSampleAttachmentsArray(sample, false);
    if (attachments && CFArrayGetCount(attachments) > 0) {
        CFDictionaryRef a = CFArrayGetValueAtIndex(attachments, 0);
        keyframe = !CFDictionaryContainsKey(a, kCMSampleAttachmentKey_NotSync);
    }
    static const uint8_t startCode[4] = {0, 0, 0, 1};
    NSMutableData *out = [NSMutableData data];
    CMFormatDescriptionRef format = CMSampleBufferGetFormatDescription(sample);
    int lengthSize = 4;
    if (keyframe) {
        size_t count = 0;
        CMVideoFormatDescriptionGetH264ParameterSetAtIndex(format, 0, NULL, NULL, &count, &lengthSize);
        for (size_t i = 0; i < count; i++) {
            const uint8_t *ps = NULL;
            size_t len = 0;
            if (CMVideoFormatDescriptionGetH264ParameterSetAtIndex(format, i, &ps, &len, NULL, NULL) == noErr) {
                [out appendBytes:startCode length:4];
                [out appendBytes:ps length:len];
            }
        }
    } else {
        CMVideoFormatDescriptionGetH264ParameterSetAtIndex(format, 0, NULL, NULL, NULL, &lengthSize);
    }
    CMBlockBufferRef block = CMSampleBufferGetDataBuffer(sample);
    size_t total = CMBlockBufferGetDataLength(block);
    NSMutableData *avcc = [NSMutableData dataWithLength:total];
    if (CMBlockBufferCopyDataBytes(block, 0, total, avcc.mutableBytes) != kCMBlockBufferNoErr) return;
    // VideoToolbox emits length-prefixed NAL units; the wire carries Annex B start codes.
    const uint8_t *p = avcc.bytes;
    size_t at = 0;
    while (at + lengthSize <= total) {
        uint32_t len = 0;
        for (int i = 0; i < lengthSize; i++) len = (len << 8) | p[at + i];
        at += lengthSize;
        if (at + len > total) break;
        [out appendBytes:startCode length:4];
        [out appendBytes:p + at length:len];
        at += len;
    }
    CMTime pts = CMSampleBufferGetPresentationTimeStamp(sample);
    int64_t micros = CMTIME_IS_VALID(pts) ? (int64_t)(CMTimeGetSeconds(pts) * 1e6) : 0;
    [streamer deliver:out keyframe:keyframe micros:micros];
}

@end

@implementation DPInput {
    CGEventSourceRef _source;
    NSMutableSet<NSNumber *> *_keys;
    uint32_t _buttons;
    CGPoint _last;
    CGEventFlags _flags;
}

- (instancetype)init {
    if ((self = [super init])) {
        _source = CGEventSourceCreate(kCGEventSourceStateHIDSystemState);
        _keys = [NSMutableSet set];
    }
    return self;
}

- (void)dealloc {
    if (_source) CFRelease(_source);
}

// Remote coordinates are points relative to the display; clamp so input never lands elsewhere.
- (CGPoint)pointX:(double)x y:(double)y display:(uint32_t)displayID {
    CGRect b = CGDisplayBounds(displayID);
    double px = MIN(MAX(x, 0), b.size.width - 1);
    double py = MIN(MAX(y, 0), b.size.height - 1);
    return CGPointMake(b.origin.x + px, b.origin.y + py);
}

- (void)post:(CGEventRef)event {
    if (!event) return;
    CGEventPost(kCGHIDEventTap, event);
    CFRelease(event);
}

- (void)moveToX:(double)x y:(double)y onDisplay:(uint32_t)displayID {
    _last = [self pointX:x y:y display:displayID];
    CGEventType type = kCGEventMouseMoved;
    CGMouseButton button = kCGMouseButtonLeft;
    if (_buttons & 1) {
        type = kCGEventLeftMouseDragged;
    } else if (_buttons & 2) {
        type = kCGEventRightMouseDragged;
        button = kCGMouseButtonRight;
    } else if (_buttons & 4) {
        type = kCGEventOtherMouseDragged;
        button = kCGMouseButtonCenter;
    }
    CGEventRef e = CGEventCreateMouseEvent(_source, type, _last, button);
    CGEventSetFlags(e, _flags);
    [self post:e];
}

- (void)button:(int32_t)button pressed:(BOOL)pressed clicks:(int32_t)clicks x:(double)x y:(double)y onDisplay:(uint32_t)displayID {
    _last = [self pointX:x y:y display:displayID];
    CGEventType type;
    CGMouseButton cg;
    switch (button) {
        case 1: type = pressed ? kCGEventRightMouseDown : kCGEventRightMouseUp; cg = kCGMouseButtonRight; break;
        case 2: type = pressed ? kCGEventOtherMouseDown : kCGEventOtherMouseUp; cg = kCGMouseButtonCenter; break;
        default: type = pressed ? kCGEventLeftMouseDown : kCGEventLeftMouseUp; cg = kCGMouseButtonLeft; break;
    }
    uint32_t bit = 1u << (button < 0 || button > 2 ? 0 : button);
    if (pressed) _buttons |= bit; else _buttons &= ~bit;
    CGEventRef e = CGEventCreateMouseEvent(_source, type, _last, cg);
    CGEventSetIntegerValueField(e, kCGMouseEventClickState, MAX(1, clicks));
    CGEventSetFlags(e, _flags);
    [self post:e];
}

- (void)scrollX:(double)dx y:(double)dy precise:(BOOL)precise {
    CGScrollEventUnit unit = precise ? kCGScrollEventUnitPixel : kCGScrollEventUnitLine;
    [self post:CGEventCreateScrollWheelEvent2(_source, unit, 2, (int32_t)dy, (int32_t)dx, 0)];
}

- (void)key:(uint16_t)keyCode pressed:(BOOL)pressed flags:(uint64_t)flags {
    _flags = (CGEventFlags)flags;
    if (pressed) [_keys addObject:@(keyCode)]; else [_keys removeObject:@(keyCode)];
    CGEventRef e = CGEventCreateKeyboardEvent(_source, keyCode, pressed);
    CGEventSetFlags(e, _flags);
    [self post:e];
}

- (void)releaseAll {
    _flags = 0;
    for (NSNumber *k in [_keys copy]) {
        CGEventRef e = CGEventCreateKeyboardEvent(_source, k.unsignedShortValue, false);
        CGEventSetFlags(e, 0);
        [self post:e];
    }
    [_keys removeAllObjects];
    if (_buttons & 1) [self post:CGEventCreateMouseEvent(_source, kCGEventLeftMouseUp, _last, kCGMouseButtonLeft)];
    if (_buttons & 2) [self post:CGEventCreateMouseEvent(_source, kCGEventRightMouseUp, _last, kCGMouseButtonRight)];
    if (_buttons & 4) [self post:CGEventCreateMouseEvent(_source, kCGEventOtherMouseUp, _last, kCGMouseButtonCenter)];
    _buttons = 0;
}

@end
