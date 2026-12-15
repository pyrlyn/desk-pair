#import "DPClientMedia.h"
#import <AppKit/AppKit.h>
#import <CoreMedia/CoreMedia.h>
#import <VideoToolbox/VideoToolbox.h>

@implementation DPVideoDecoder {
    DPDecodedHandler _handler;
    CMVideoFormatDescriptionRef _format;
    VTDecompressionSessionRef _session;
    NSData *_sps;
    NSData *_pps;
}

static void DPDecoded(void *refcon, void *frameRefcon, OSStatus status, VTDecodeInfoFlags flags,
                      CVImageBufferRef image, CMTime pts, CMTime duration) {
    if (status != noErr || !image) return;
    DPVideoDecoder *decoder = (__bridge DPVideoDecoder *)refcon;
    CVPixelBufferLockBaseAddress(image, kCVPixelBufferLock_ReadOnly);
    size_t width = CVPixelBufferGetWidth(image);
    size_t height = CVPixelBufferGetHeight(image);
    size_t stride = CVPixelBufferGetBytesPerRow(image);
    const uint8_t *base = CVPixelBufferGetBaseAddress(image);
    NSMutableData *out = [NSMutableData dataWithLength:width * height * 4];
    uint8_t *dst = out.mutableBytes;
    for (size_t y = 0; y < height; y++) memcpy(dst + y * width * 4, base + y * stride, width * 4);
    CVPixelBufferUnlockBaseAddress(image, kCVPixelBufferLock_ReadOnly);
    decoder->_handler(out, (int32_t)width, (int32_t)height);
}

- (instancetype)initWithHandler:(DPDecodedHandler)handler {
    if ((self = [super init])) _handler = [handler copy];
    return self;
}

- (void)dealloc {
    [self reset];
}

- (void)reset {
    if (_session) {
        VTDecompressionSessionInvalidate(_session);
        CFRelease(_session);
        _session = NULL;
    }
    if (_format) {
        CFRelease(_format);
        _format = NULL;
    }
    _sps = nil;
    _pps = nil;
}

- (BOOL)ensureSessionWithSPS:(NSData *)sps pps:(NSData *)pps {
    if (_session && [sps isEqualToData:_sps] && [pps isEqualToData:_pps]) return YES;
    [self reset];
    const uint8_t *sets[2] = {sps.bytes, pps.bytes};
    size_t sizes[2] = {sps.length, pps.length};
    if (CMVideoFormatDescriptionCreateFromH264ParameterSets(kCFAllocatorDefault, 2, sets, sizes, 4, &_format) != noErr) return NO;
    NSDictionary *attrs = @{(__bridge NSString *)kCVPixelBufferPixelFormatTypeKey: @(kCVPixelFormatType_32BGRA)};
    VTDecompressionOutputCallbackRecord callback = {DPDecoded, (__bridge void *)self};
    if (VTDecompressionSessionCreate(kCFAllocatorDefault, _format, NULL, (__bridge CFDictionaryRef)attrs, &callback, &_session) != noErr) {
        [self reset];
        return NO;
    }
    _sps = sps;
    _pps = pps;
    return YES;
}

- (BOOL)decode:(NSData *)annexB {
    const uint8_t *p = annexB.bytes;
    size_t n = annexB.length;
    NSMutableArray<NSData *> *units = [NSMutableArray array];
    size_t start = SIZE_MAX;
    for (size_t i = 0; i + 3 <= n; i++) {
        BOOL three = p[i] == 0 && p[i + 1] == 0 && p[i + 2] == 1;
        if (!three) continue;
        if (start != SIZE_MAX) {
            size_t end = i;
            while (end > start && p[end - 1] == 0) end--;
            [units addObject:[NSData dataWithBytes:p + start length:end - start]];
        }
        start = i + 3;
        i += 2;
    }
    if (start != SIZE_MAX && start < n) [units addObject:[NSData dataWithBytes:p + start length:n - start]];

    NSData *sps = nil, *pps = nil;
    NSMutableData *avcc = [NSMutableData data];
    for (NSData *u in units) {
        if (u.length == 0) continue;
        uint8_t type = ((const uint8_t *)u.bytes)[0] & 0x1F;
        if (type == 7) { sps = u; continue; }
        if (type == 8) { pps = u; continue; }
        uint32_t len = CFSwapInt32HostToBig((uint32_t)u.length);
        [avcc appendBytes:&len length:4];
        [avcc appendData:u];
    }
    if (sps && pps && ![self ensureSessionWithSPS:sps pps:pps]) return NO;
    if (!_session || avcc.length == 0) return NO;

    CMBlockBufferRef block = NULL;
    if (CMBlockBufferCreateWithMemoryBlock(kCFAllocatorDefault, NULL, avcc.length, kCFAllocatorDefault, NULL, 0, avcc.length,
                                           kCMBlockBufferAssureMemoryNowFlag, &block) != kCMBlockBufferNoErr) return NO;
    CMBlockBufferReplaceDataBytes(avcc.bytes, block, 0, avcc.length);
    CMSampleBufferRef sample = NULL;
    size_t sampleSize = avcc.length;
    OSStatus s = CMSampleBufferCreateReady(kCFAllocatorDefault, block, _format, 1, 0, NULL, 1, &sampleSize, &sample);
    CFRelease(block);
    if (s != noErr) return NO;
    VTDecodeInfoFlags info = 0;
    s = VTDecompressionSessionDecodeFrame(_session, sample, 0, NULL, &info);
    CFRelease(sample);
    if (s == kVTInvalidSessionErr) [self reset];
    return s == noErr;
}

@end

static DPKeyHandler gKeyHandler;
static id gKeyMonitor;

static NSEventModifierFlags DPFlagForModifierKey(unsigned short keyCode) {
    switch (keyCode) {
        case 56: case 60: return NSEventModifierFlagShift;
        case 59: case 62: return NSEventModifierFlagControl;
        case 58: case 61: return NSEventModifierFlagOption;
        case 55: case 54: return NSEventModifierFlagCommand;
        case 57: return NSEventModifierFlagCapsLock;
        case 63: return NSEventModifierFlagFunction;
        default: return 0;
    }
}

@implementation DPKeyboard

+ (void)installHandler:(DPKeyHandler)handler {
    gKeyHandler = [handler copy];
    if (gKeyMonitor) return;
    NSEventMask mask = NSEventMaskKeyDown | NSEventMaskKeyUp | NSEventMaskFlagsChanged;
    gKeyMonitor = [NSEvent addLocalMonitorForEventsMatchingMask:mask handler:^NSEvent *(NSEvent *event) {
        NSEventModifierFlags flags = event.modifierFlags & NSEventModifierFlagDeviceIndependentFlagsMask;
        BOOL pressed;
        if (event.type == NSEventTypeFlagsChanged) {
            NSEventModifierFlags bit = DPFlagForModifierKey(event.keyCode);
            if (!bit) return event;
            pressed = (flags & bit) != 0;
        } else {
            pressed = event.type == NSEventTypeKeyDown;
        }
        return gKeyHandler(event.keyCode, pressed, flags) ? nil : event;
    }];
}

+ (void)onResignActive:(void (^)(void))handler {
    [[NSNotificationCenter defaultCenter] addObserverForName:NSApplicationDidResignActiveNotification
                                                      object:nil
                                                       queue:NSOperationQueue.mainQueue
                                                  usingBlock:^(NSNotification *note) { handler(); }];
}

@end
