# Native API audit for 4.0.0

Audit date: 2026-11-03.

The Android, iOS, macOS, and Web implementations were checked against the
SDKs installed on the development machine rather than inferred from method
names alone.

## Sources checked

- Flutter 3.47.8 / Dart 3.13.7.
- Android SDK `android-36.1` AOSP sources:
  - `android/bluetooth/BluetoothAdapter.java`
  - `android/bluetooth/BluetoothDevice.java`
  - `android/bluetooth/BluetoothGatt.java`
  - `android/bluetooth/BluetoothGattCallback.java`
  - `android/bluetooth/BluetoothGattServer.java`
  - `android/bluetooth/BluetoothGattServerCallback.java`
  - `android/bluetooth/BluetoothManager.java`
  - `android/bluetooth/le/BluetoothLeScanner.java`
- Xcode 27.2 iOS and macOS CoreBluetooth headers:
  - `CBCentralManager.h`
  - `CBPeripheral.h`
  - `CBPeripheralManager.h`
  - `CBCharacteristic.h`
  - `CBDescriptor.h`
  - `CBService.h`
  - `CBUUID.h`
- Flutter's `web` 1.1.2 JS interop package and the browser Web Bluetooth
  interfaces used by Chrome.

## API mapping highlights

| Area | Android | iOS / macOS | Web |
| --- | --- | --- | --- |
| Adapter state/info | `BluetoothAdapter`, `BluetoothManager` | `CBCentralManager.state`, `CBManager.authorization` | `navigator.bluetooth.getAvailability()` |
| BLE scan | `BluetoothLeScanner.startScan/stopScan` | `scanForPeripherals/stopScan` | `requestDevice()` chooser (not passive scanning) |
| Classic scan | `BluetoothAdapter.startDiscovery` | Unsupported | Unsupported |
| BLE connect | `BluetoothDevice.connectGatt` | `connect/cancelPeripheralConnection` | `BluetoothDevice.gatt.connect/disconnect` |
| Service/characteristic/descriptor discovery | `BluetoothGatt.discoverServices` | explicit `discoverServices`, `discoverIncludedServices`, characteristics, then descriptors | `getPrimaryServices`, `getCharacteristics`, `getDescriptors` |
| Characteristic read/write | `BluetoothGatt`; API 33 byte-array overloads with legacy fallback | `readValue` / `writeValue` | `readValue`, `writeValueWithResponse`, `writeValueWithoutResponse` |
| Notifications | `setCharacteristicNotification` plus CCCD write | `setNotifyValue` | `startNotifications` / `stopNotifications` |
| MTU / PHY / connection priority | `requestMtu`, `readPhy`, `setPreferredPhy`, `requestConnectionPriority` | No public MTU, PHY, or priority control | No public MTU, PHY, or priority control |
| Bonding | `createBond`; `removeBond` is a hidden platform method | System-managed | System-managed |
| Advertising | `BluetoothLeAdvertiser` | `CBPeripheralManager.startAdvertising` | Unsupported |
| Local GATT server | `BluetoothGattServer` | `CBPeripheralManager` + mutable services/characteristics | Unsupported |
| Classic RFCOMM | `BluetoothSocket`, `BluetoothServerSocket` | Unsupported | Unsupported |

## Corrections confirmed by the audit

- CoreBluetooth's `CBUUID(string:)` raises an uncatchable Objective-C exception
  for malformed strings. The Apple backends now validate and canonicalize UUIDs
  before constructing `CBUUID`, including GATT operation lookup keys.
- Android `BluetoothManager.getConnectedDevices(GATT)` has no service filter.
  The backend now returns the authoritative connected-device list instead of
  incorrectly filtering on not-yet-discovered `BluetoothGatt.services`.
- Android `BluetoothAdapter.getAddress()` can require the signature-level
  `LOCAL_MAC_ADDRESS` permission. Adapter info now treats name/address as
  optional and does not fail capability discovery when the address is hidden.
- Web Bluetooth `requestDevice()` requires transient user activation. The Web
  backend no longer awaits an availability query before opening the chooser.
- Web Bluetooth has no page API for cancelling an open `requestDevice()` chooser.
  A local timeout would end the plugin session while the chooser remains open and
  discard the user's eventual selection, so the Web backend now ignores `timeout`
  for this operation.
- Web Bluetooth ANDs service UUIDs inside a single filter. The backend now emits
  one filter per requested UUID so multiple UUIDs retain Android/Apple OR
  semantics.
- `BluetoothGattService.addService()` is the public Android API for adding an
  included service. Included services are wired and registered before their
  parent services so their instance IDs are available.
- Android does not synthesize a CCCD for local notify/indicate characteristics.
  The backend now adds `0x2902` automatically unless the caller supplied it;
  without this descriptor, centrals report a GATT `Not supported` error when
  subscribing.
- CoreBluetooth requires `discoverIncludedServices` explicitly. Apple service
  discovery now walks included services before completing.
- Local GATT attribute values are bounded to the ATT maximum of 512 bytes.
- Android runtime-permission checks now persist whether a permission was
  requested so `checkPermissions()` can distinguish a first-use
  `notDetermined` state from a later denial and a `permanentlyDenied` state.
- iOS/macOS permission requests wait for `CBManager.authorization` to resolve
  instead of returning after a fixed short delay.

## Deliberate platform limitations

- `CBMutableDescriptor` validates the Objective-C value type for standard
  descriptors. Characteristic User Description (`0x2901`) now receives an
  `NSString`, while Presentation Format (`0x2904`) remains `Data`. Extended
  Properties, CCCD, and Server Configuration descriptors are created by
  CoreBluetooth and are not added manually.
- `CBPeripheralManager` has no callback for a central connecting or
  disconnecting, and its ATT request callback does not identify descriptor-level
  requests independently. Apple local-server connection and descriptor events
  therefore remain platform limitations rather than missing Dart API methods.
- Apple platforms do not expose Classic RFCOMM, adapter renaming, programmatic
  Bluetooth power control, bonding management, MTU negotiation, PHY selection,
  or connection-priority control through public APIs.
- Web Bluetooth does not expose passive scanning, RSSI, MTU, PHY, bonding,
  advertising, local GATT server, or Classic RFCOMM APIs.
- Web device/service access remains constrained by browser permissions and the
  services authorized during `requestDevice()`.
