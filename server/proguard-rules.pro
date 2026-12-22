# Preserve generic signatures and annotations used by Gson and InputModel validation
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,AnnotationDefault

# Keep annotations used at runtime
-keep @interface io.py2nium.server.common.annotation.** { *; }

# Keep Gson request/response DTOs and InputModel subclasses
-keep class io.py2nium.server.model.api.** { *; }
-keep class io.py2nium.server.model.GetAppInfoModel { *; }
-keep class io.py2nium.server.http.Py2niumResponse$Error { *; }

# Keep JNI native methods and class entrypoints
-keep class io.py2nium.server.utils.ImageLocator {
    native <methods>;
}

# Keep UiAutomator classes and members accessed via reflection
-keep class androidx.test.uiautomator.GestureController { *; }
-keep class androidx.test.uiautomator.Gestures { *; }
-keep class androidx.test.uiautomator.PointerGesture { *; }
-keep class androidx.test.uiautomator.UiDevice {
    android.view.Display getDisplayById(int);
    android.graphics.Point getDisplaySize(int);
    void waitRotationComplete(int, int);
    void rotateWithCommand(int, int);
}
-keep class androidx.test.uiautomator.UiObject2 {
    static final int DEFAULT_*_SPEED;
    static final float DEFAULT_GESTURE_MARGIN_PERCENT;
}
-keep class androidx.test.uiautomator.InteractionController { *; }

# Keep instrumentation server stub entrypoint
-keep class io.py2nium.server.Py2niumAutomatorStub { *; }

# Optional / compile-only references reported by R8
# Conscrypt legacy platform adapters
-dontwarn com.android.org.conscrypt.SSLParametersImpl
-dontwarn org.apache.harmony.xnet.provider.jsse.SSLParametersImpl

# libadb-android compile-only annotation
-dontwarn io.github.muntashirakon.adb.AdbProtocol$AuthType

# Saxon-HE desktop StAX APIs unavailable on Android
-dontwarn javax.xml.stream.Location
-dontwarn javax.xml.stream.XMLEventWriter
-dontwarn javax.xml.stream.XMLStreamException
-dontwarn javax.xml.stream.XMLStreamReader
-dontwarn javax.xml.stream.XMLStreamWriter
-dontwarn javax.xml.stream.events.EntityDeclaration
-dontwarn javax.xml.transform.stax.StAXResult
-dontwarn javax.xml.transform.stax.StAXSource

# Netty optional logging backends and JetBrains Async annotations
-dontwarn org.apache.log4j.Level
-dontwarn org.apache.log4j.Logger
-dontwarn org.apache.log4j.Priority
-dontwarn org.apache.logging.log4j.Level
-dontwarn org.apache.logging.log4j.LogManager
-dontwarn org.apache.logging.log4j.Logger
-dontwarn org.apache.logging.log4j.message.MessageFactory
-dontwarn org.apache.logging.log4j.spi.ExtendedLogger
-dontwarn org.apache.logging.log4j.spi.ExtendedLoggerWrapper
-dontwarn org.jetbrains.annotations.Async$Execute
-dontwarn org.jetbrains.annotations.Async$Schedule
-dontwarn org.slf4j.ILoggerFactory
-dontwarn org.slf4j.Logger
-dontwarn org.slf4j.LoggerFactory
-dontwarn org.slf4j.Marker
-dontwarn org.slf4j.helpers.FormattingTuple
-dontwarn org.slf4j.helpers.MessageFormatter
-dontwarn org.slf4j.helpers.NOPLoggerFactory
-dontwarn org.slf4j.spi.LocationAwareLogger