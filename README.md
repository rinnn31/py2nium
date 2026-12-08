<p align="center">
  <img src="img/logo.png" />
</p>

# Py2nium Server

The project is an automation application built on the Android UiAutomator framework, allowing you to control mobile devices through API calls. It is based on the structure of [Appium server](https://github.com/appium/appium-uiautomator2-server), modified and optimized for device control rather than just running UI tests. In addition, the project also allows you to run the server directly on your mobile device, eliminating dependency on a PC.

## Contents

- [Building](#building)
- [Py2nium Runner App](#py2nium-runner-app)
- [Document](#document)
- [Contributing](#contributing)
- [License](#license)
- [Related](#related)

## Building

- Build server core app and testApp

```
gradlew task :server:assembleDebug :server:assembleDebugAndroidTest
```


## Py2nium Runner App

This application utilizes executable files with specific permissions such as 'su' or connects directly to the adbd process by using [ADB Android Lib](https://github.com/MuntashirAkon/libadb-android) to enable the execution of instrumentation tests. To run the server, open the app, select the appropriate method, provide the necessary information, and press start.

NOTE: Typically, for Android 10 and earlier, you need to run 'adb tcpip <port>' first to allow adbd to listen on that port, which requires an initial USB debugging connection via ADB xD. Alternatively, you can modify the ROM to make adbd listen on a specific port by default. Starting with Android 11, direct access to adbd is no longer possible, and you must use wireless debugging with a pairing code. You might need to split your screen—one side to keep the wireless debugging interface open with the pairing code available, and the other to launch the Py2nium app to connect using that code.

### Start service via commandline or android java/kotlin code

You can start the service using the adb shell:

```
adb shell am start-service -n io.py2nium.server/.Py2niumRunnerService [extras]

// From Android 8, you need to use this command instead
adb shell am start-foreground-service -n io.py2nium.server/.Py2niumRunnerService [extras]
```

Or with Java/Kotlin code:

```
Intent intent = new Intent();
intent.setClassName("io.py2nium.runner", "io.py2nium.server.gui.core.TestRunnerService")

Bundle bundle = new Bundle();
bundle.putInt("method", 1);
bundle.putInt("adbPort", 5555);

intent.putExtras(bundle);
ContextCompat.startService(context, intent);
```

Some extras:

| Extra            | Type   | Description                                                                                                                      |
| ---------------- | ------ | -------------------------------------------------------------------------------------------------------------------------------- |
| method`required` | int    | `1` for using adb method.`2` for using root method.`0` will let service finds available method                         |
| adbPort          | int    | The port that adbd is currently listening on. This extra is required if you use adb method                                  |
| pairingCode      | int    | The code will be used to connect to adbd on Android 11+                                                                          |
| suBinaryPath     | String | The path to the executable file that can run commands with special privileges.This extra is required if you use root method |

In addition, the service also sends some special parameters to the server for the startup process. For more information, see [Py2niumRunnerService.java]() and [ServerInstrumentation.java]()

## Document

All information about API calling [here]()

## CONTRIBUTING

We'd love your help! Fork the repo, make your changes, and send a pull request. For bugs or ideas, just open an issue. Thanks for contributing!

### CONTRIBUTORS

<a href="https://github.com/rinnn31/py2nium/graphs/contributors">
    <img src="https://contrib.rocks/image?repo=rinnn31/py2nium"/>
</a>

### LICENSE
[Apache License 2.0](https://choosealicense.com/licenses/apache-2.0/)

## Related

Here are all related projects

[appium-uiautomator2-server](https://github.com/appium/appium-uiautomator2-server)\
[libadb-android](https://github.com/MuntashirAkon/libadb-android)

