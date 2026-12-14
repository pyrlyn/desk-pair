# First-party Zig packages

No native packages have been implemented yet. Place each future package in its own directory here, with its own build configuration, public interface, tests, and a short README.

Keep dependencies explicit. Do not rely on parent-directory imports or private Kotlin modules. Document the C ABI version, ownership and lifetime of buffers, and error behavior at the Kotlin/Native boundary. A package should build and test outside the application tree before it is extracted.
