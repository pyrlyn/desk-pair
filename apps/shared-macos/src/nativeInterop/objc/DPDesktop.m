#import "DPDesktop.h"
#import <AppKit/AppKit.h>

/// Transparent to clicks, so Compose keeps receiving the mouse; it only takes part in drags.
@interface DPDropView : NSView
@property (nonatomic, copy) DPPathsHandler handler;
@end

@implementation DPDropView

- (NSView *)hitTest:(NSPoint)point {
    return nil;
}

- (NSDragOperation)draggingEntered:(id<NSDraggingInfo>)sender {
    return NSDragOperationCopy;
}

- (NSDragOperation)draggingUpdated:(id<NSDraggingInfo>)sender {
    return NSDragOperationCopy;
}

- (BOOL)performDragOperation:(id<NSDraggingInfo>)sender {
    NSArray<NSURL *> *urls = [sender.draggingPasteboard readObjectsForClasses:@[NSURL.class]
                                                                      options:@{NSPasteboardURLReadingFileURLsOnlyKey: @YES}];
    NSMutableArray<NSString *> *paths = [NSMutableArray array];
    for (NSURL *url in urls) {
        NSNumber *isFile = nil;
        [url getResourceValue:&isFile forKey:NSURLIsRegularFileKey error:nil];
        if (isFile.boolValue) [paths addObject:url.path];
    }
    if (paths.count == 0) return NO;
    self.handler(paths);
    return YES;
}

@end

@implementation DPDesktop

+ (void)chooseFiles:(DPPathsHandler)handler {
    NSOpenPanel *panel = [NSOpenPanel openPanel];
    panel.canChooseFiles = YES;
    panel.canChooseDirectories = NO;
    panel.allowsMultipleSelection = YES;
    panel.prompt = @"Send";
    NSMutableArray<NSString *> *paths = [NSMutableArray array];
    if ([panel runModal] == NSModalResponseOK) {
        for (NSURL *url in panel.URLs) [paths addObject:url.path];
    }
    handler(paths);
}

+ (BOOL)acceptDropsOnWindowTitled:(NSString *)title handler:(DPPathsHandler)handler {
    for (NSWindow *window in NSApplication.sharedApplication.windows) {
        if (![window.title isEqualToString:title]) continue;
        NSView *content = window.contentView;
        DPDropView *drop = [[DPDropView alloc] initWithFrame:content.bounds];
        drop.autoresizingMask = NSViewWidthSizable | NSViewHeightSizable;
        drop.handler = handler;
        [drop registerForDraggedTypes:@[NSPasteboardTypeFileURL]];
        [content addSubview:drop positioned:NSWindowAbove relativeTo:nil];
        return YES;
    }
    return NO;
}

+ (void)revealInFinder:(NSString *)path {
    [[NSWorkspace sharedWorkspace] activateFileViewerSelectingURLs:@[[NSURL fileURLWithPath:path]]];
}

+ (NSString *)downloadsDirectory {
    NSURL *url = [NSFileManager.defaultManager URLsForDirectory:NSDownloadsDirectory inDomains:NSUserDomainMask].firstObject;
    return url.path ?: NSHomeDirectory();
}

@end
