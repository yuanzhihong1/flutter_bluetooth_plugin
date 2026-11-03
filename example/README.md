# flutter_bluetooth_plugin Example

This example is a Cupertino-based Bluetooth testing console for the
`flutter_bluetooth_plugin` package. It is designed to exercise as much of the
plugin API surface as possible from one app.

## What it covers

- Platform/version, adapter state, adapter info, permission checks, permission
  requests, Bluetooth settings, and adapter-name updates
- BLE scanning with service UUID filters, duplicate-event control, BLE/Classic
  scan modes, bonded-device loading, connected-device loading, and device lookup
- BLE connection state, service discovery, characteristic reads/writes,
  descriptor reads/writes, notifications, RSSI, MTU, maximum write length, PHY,
  connection priority, and bond/unbond flows
- Local GATT server setup, BLE advertising, scan-response data, local
  characteristic updates, notifications/indications, and service cleanup
- Android Classic RFCOMM client/server socket actions
- A live event log for every plugin event stream

## Requirements

Flutter 3.22 or newer and Dart 3.4 or newer. The example uses the same
minimum toolchain as the package.

## Run

```sh
flutter pub get
flutter run
```

For Web Bluetooth, run on HTTPS or localhost and trigger scanning from the app
button so the browser can open the device chooser.

## Manual Web-to-iOS cross-platform probe

The default integration probe is skipped so normal test runs stay hermetic. For
a physical-device interop check, start the probe on an iOS device:

```sh
flutter test integration_test/peripheral_cross_platform_test.dart \
  -d <ios-device-id> \
  --dart-define=RUN_CROSS_PLATFORM_PERIPHERAL_TEST=true
```

Wait for `CROSS_READY`, run the example on Chrome, select the advertised FFF0
device, discover services, subscribe to notifications, and write the strings
`WEB_WITH` and `WEB_NO_RSP`. The iOS probe passes after receiving both writes.
