#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

typedef void (^DPPathsHandler)(NSArray<NSString *> *paths);

/// AppKit pieces Compose for macOS does not offer: file pickers and file drops.
@interface DPDesktop : NSObject
/// Lets the user pick files (not folders); calls back with nothing when cancelled.
+ (void)chooseFiles:(DPPathsHandler)handler;
/// Accepts files dropped anywhere on the window with this title. Returns NO if no such window.
+ (BOOL)acceptDropsOnWindowTitled:(NSString *)title handler:(DPPathsHandler)handler;
+ (void)revealInFinder:(NSString *)path;
+ (NSString *)downloadsDirectory;
@end

NS_ASSUME_NONNULL_END
