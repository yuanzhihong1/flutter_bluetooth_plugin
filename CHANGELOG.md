## 4.0.0 - 2026-11-03

* Fixed Android 12+ BLE scan results being filtered on devices such as MIUI when location access is denied by declaring `BLUETOOTH_SCAN` with `neverForLocation`.
* Added unified `BluetoothScanEvent`/`scanEvents` plus `BluetoothScanStateEvent`/`scanStateChanges` so apps can react to scan results, failures, start/stop lifecycle events, and stop reasons in order.
* Hardened Android GATT operations to require a fully connected `BluetoothGatt`, serialize write-without-response operations, and report scan stop reasons.
* Hardened iOS and macOS GATT operations with connected-state guards, canonical peripheral UUID operation keys, characteristic property validation, read value events, asynchronous local service registration, and advertising start timeouts.
* Hardened Web Bluetooth scanning with chooser reentrancy protection, local stop/timeout lifecycle events, stale chooser result suppression, and Bluetooth UUID alias normalization.
* Audited the Android, iOS, macOS, and Web channel implementations against the locally installed Android SDK, CoreBluetooth headers, Flutter Web APIs, and Web Bluetooth interfaces.
* Fixed malformed Bluetooth UUIDs reaching CoreBluetooth and raising an uncatchable Objective-C exception; all Apple UUID comparisons and `CBUUID` construction now use a validated canonical form.
* Fixed Web Bluetooth `startScan()` awaiting an availability query before `requestDevice()`, which could consume transient user activation; multiple service UUIDs are now OR filters instead of one AND filter.
* Fixed Web Bluetooth `timeout` handling: the browser chooser cannot be cancelled by the page, so the local chooser session now stays alive until the user selects or cancels instead of discarding a valid selection after the timer fires.
* Fixed the example's Android advertiser payload exceeding the 31-byte legacy advertising limit by moving the display name to a compact scan response.
* Fixed Android local GATT server notify/indicate characteristics by automatically adding the required CCCD descriptor when callers do not provide one, allowing Web and native centrals to subscribe.
* Fixed Apple local User Description descriptors by bridging their byte payload to `NSString`; passing `Data` made `CBMutableDescriptor` terminate the app with an Objective-C assertion.
* Fixed Apple adapter state/info queries returning `unknown` before `CBCentralManager` finished its asynchronous initial state callback; queries now wait for the resolved state.
* Canonicalized Apple service, characteristic, and descriptor UUIDs in scan/service/event payloads to lowercase, matching Android and Web consumers.
* Added a manual Web-to-iOS peripheral interoperability probe covering discovery, notification, characteristic read/write, and cross-platform write validation.
* Documented that `CBPeripheralManager` cannot report central connection or descriptor-level read/write events before/without the corresponding CoreBluetooth callbacks.
* Implemented local GATT `includedServices` wiring on Android and Apple platforms, and discover included services recursively on iOS/macOS clients.
* Made Android adapter information resilient to the signature-level local MAC address restriction, aligned connected-device lookup with `BluetoothManager`, and fully clean up scanning, GATT, advertising, server, and Classic resources when Bluetooth turns off.
* Completed the native permission flow: Android now tracks prior permission requests to report `notDetermined`/`denied`/`permanentlyDenied`, while iOS/macOS trigger CoreBluetooth authorization and wait for the resolved `CBManager.authorization` state.
* **Breaking:** Local GATT server identifiers now require valid 4-, 8-, or 128-bit Bluetooth UUIDs, and local GATT attribute values are limited to the ATT maximum of 512 bytes. Equivalent UUID aliases are treated as duplicates.
* **Breaking:** Raised the stated minimum Flutter version to `3.22.0`, matching the Dart `3.4.0` minimum required by the implementation.
* Updated the example app to drive scanning UI from `scanEvents`.
* Aligned the English and Chinese guides with the current API, including scan lifecycle events, the GATT server event enum, MTU bounds, and typed byte payload rules.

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
