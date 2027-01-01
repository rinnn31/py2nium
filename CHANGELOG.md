# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [0.1.0-beta.1] - 2027-01-01

First pre-release of **Py2nium Server**.

### Added

- **HTTP Automation Server (`/py2nium/*`)**: Netty-based HTTP/1.1 server built on Android UiAutomator with standardized JSON response/error envelopes and `X-Api-Version` SemVer 2.0.0 response header.
- **UI Element Discovery & Interaction**: Find elements by resource-id, text, class, description, XPath (Saxon-HE), and bounds; perform click, double-click, drag, swipe, fling, pinch, text input, accessibility actions, and node tree traversal.
- **Screen Gestures**: Coordinate-based click, double-click, swipe, drag, and multi-pointer gesture injection.
- **Device Control**: Device info, UI hierarchy XML dump, shell command execution, key events, display rotation, network toggles (Wi-Fi, mobile data, airplane mode), clipboard read/write/clear, global actions, toast display, and accessibility event querying/waiting.
- **Capture & Native Image Matching**: Screenshot capture (Base64 or file output, scaling/cropping) and OpenCV/JNI template matching (`/py2nium/capture/match`, `/py2nium/capture/match_list`).
- **App Management**: List installed packages, inspect package info, and install `.apk` / `.xapk` packages with raw `pm install` `flags` and automatic ABI split filtering against `Build.SUPPORTED_ABIS`.
- **On-Device Runner App**: Material 3 Android UI supporting ADB wireless pairing, ADB TCP, and root server startup modes.
- **Build**: Build-time SemVer 2.0.0 validation in `server/build.gradle` for SDK API contract compliance.

### Fixed & Improved

- Optimized Netty threading, reflection caching, Saxon XPath compilation, XML hierarchy dumping, shell execution, and native image memory handling.
- Serialized ADB mDNS discovery and prevented PTY SIGHUP during on-device server startup.
