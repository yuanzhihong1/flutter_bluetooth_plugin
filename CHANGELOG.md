## 3.0.0

* **Breaking:** Replaced ambiguous stream and capability names with `adapterStateChanges`, `connectionStateChanges`, `setCharacteristicNotificationsEnabled`, `characteristicValueEvents`, `descriptorValueEvents`, `bondStateChanges`, `isPeripheralModeSupported`, `advertisingStateChanges`, `gattServerEvents`, `classicConnectionStateChanges`, and `classicDataEvents`.
* **Breaking:** Renamed the characteristic, descriptor, and local GATT event models to `BluetoothCharacteristicValueEvent`, `BluetoothDescriptorValueEvent`, and `BluetoothGattServerEvent`.
* **Breaking:** Replaced `BluetoothDevice.type` with the strongly typed `BluetoothDevice.deviceType` and `BluetoothDeviceType` enum.
* Kept the existing Dart `>=3.4.0 <4.0.0` and Flutter `>=3.3.0` package constraints, and added minimum-compatible-toolchain CI coverage.
* Standardized every Bluetooth byte payload on typed byte data (`Uint8List` over Dart APIs and StandardMessageCodec) and reject generic numeric lists or malformed native values.
* Added strict argument and wire-schema validation for identifiers, timeouts, MTU/PHY settings, advertising data, local GATT relationships, integer fields, booleans, and nested maps.
* Added `BluetoothScanError` and `scanErrors` for asynchronous native scan failures.
* Hardened Android BLE operation serialization, callback completion, GATT server request handling, prepared writes, CCCD behavior, and Classic RFCOMM timeouts and cleanup.
* Hardened iOS and macOS CoreBluetooth operation tracking, timeouts, disconnect cleanup, local GATT reads/writes, subscriptions, notifications, and advertising state handling.
* Fixed Web Bluetooth service-filter reporting, notification listener cleanup, and browser buffer copying.
* Fixed Linux scan ownership, device type inference, descriptor parent UUIDs, and strict byte decoding.
* Fixed Windows scan validation/error events, notification configuration checks, strict byte decoding, and synchronized device/RSSI cache cleanup.
* Added cross-platform CI builds plus expanded Dart model, MethodChannel, validation, native dispatch, example, and Android unit tests.

## 2.0.0

* Standardized Bluetooth byte payload APIs on Dart `Uint8List` for characteristic, descriptor, local GATT server, scan advertisement, and Classic RFCOMM data.
* Updated MethodChannel payloads to send and receive typed byte data while keeping compatibility with legacy numeric lists from older native implementations.
* Updated Android, iOS, and macOS implementations to transfer native byte payloads as `ByteArray`, `Data`, or `FlutterStandardTypedData` instead of generic number lists.
* Updated the example app and documentation to use `Uint8List` for all Bluetooth byte payload examples.

## 1.0.0

* Initial release of the cross-platform Flutter Bluetooth plugin.
* Added adapter state/info, permission helpers, scanning, device lookup, and BLE GATT client APIs.
* Added Android, iOS, macOS, Linux BlueZ, Windows WinRT, and Web Bluetooth implementations.
* Added local GATT server and BLE advertising support on Android, iOS, and macOS.
* Added Android Classic RFCOMM, MTU, PHY, bonding, and connection priority helpers.
