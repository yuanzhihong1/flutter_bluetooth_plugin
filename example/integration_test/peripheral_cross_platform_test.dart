import 'dart:async';
import 'dart:convert';
import 'dart:typed_data';

import 'package:flutter_bluetooth_plugin/flutter_bluetooth_plugin.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:integration_test/integration_test.dart';

const bool _runManualCrossPlatformTest = bool.fromEnvironment(
  'RUN_CROSS_PLATFORM_PERIPHERAL_TEST',
);

void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();

  testWidgets(
    'manual Web-to-device peripheral interoperability probe',
    (WidgetTester tester) async {
      const String serviceUuid = '0000fff0-0000-1000-8000-00805f9b34fb';
      const String characteristicUuid = '0000fff1-0000-1000-8000-00805f9b34fb';
      const String userDescriptionUuid = '00002901-0000-1000-8000-00805f9b34fb';
      const FlutterBluetoothPlugin plugin = FlutterBluetoothPlugin();
      final String runId = DateTime.now().millisecondsSinceEpoch.toString();
      final Uint8List initialValue =
          Uint8List.fromList(utf8.encode('IOS_READY:$runId'));
      final Uint8List notifyValue =
          Uint8List.fromList(utf8.encode('IOS_NOTIFY:$runId'));
      final Completer<void> subscribed = Completer<void>();
      final Completer<void> advertising = Completer<void>();
      final Set<String> writes = <String>{};
      final Completer<void> writesReceived = Completer<void>();

      // ignore: avoid_print
      print('CROSS_STEP start');
      // ignore: avoid_print
      print('CROSS_PERMISSIONS before=${await plugin.checkPermissions()}');
      await plugin.requestPermissions();
      // ignore: avoid_print
      print('CROSS_PERMISSIONS after=${await plugin.checkPermissions()}');
      expect(await plugin.isSupported(), isTrue);
      // ignore: avoid_print
      print('CROSS_STEP supported');
      expect(await plugin.isPeripheralModeSupported(), isTrue);
      // ignore: avoid_print
      print('CROSS_STEP peripheral-supported');
      final BluetoothAdapterState state = await plugin.getAdapterState();
      // ignore: avoid_print
      print('CROSS_STEP adapter-state=$state');
      expect(state, BluetoothAdapterState.poweredOn);

      final StreamSubscription<BluetoothGattServerEvent> eventSubscription =
          plugin.gattServerEvents.listen((BluetoothGattServerEvent event) {
        // These machine-readable lines are the device-side evidence used while
        // the browser is driven manually on the host.
        // ignore: avoid_print
        print(
          'CROSS_EVENT type=${event.type.name} '
          'device=${event.deviceId ?? '-'} '
          'value=${event.value.isEmpty ? '-' : utf8.decode(event.value, allowMalformed: true)}',
        );
        if (event.type == BluetoothGattServerEventType.subscribed &&
            !subscribed.isCompleted) {
          subscribed.complete();
        }
        if (event.type == BluetoothGattServerEventType.characteristicWrite &&
            event.characteristicUuid?.toLowerCase() == characteristicUuid) {
          writes.add(utf8.decode(event.value, allowMalformed: true));
          if (writes.contains('WEB_WITH') &&
              writes.contains('WEB_NO_RSP') &&
              !writesReceived.isCompleted) {
            writesReceived.complete();
          }
        }
      });
      final StreamSubscription<BluetoothAdvertisingStateEvent>
          advertisingSubscription = plugin.advertisingStateChanges.listen(
        (BluetoothAdvertisingStateEvent event) {
          if (event.isAdvertising && !advertising.isCompleted) {
            advertising.complete();
          }
        },
      );

      try {
        await plugin.setGattServerServices(<BluetoothGattService>[
          BluetoothGattService(
            uuid: serviceUuid,
            characteristics: <BluetoothGattCharacteristic>[
              BluetoothGattCharacteristic(
                uuid: characteristicUuid,
                serviceUuid: serviceUuid,
                properties: <String>[
                  'read',
                  'write',
                  'writeWithoutResponse',
                  'notify',
                ],
                permissions: <String>['read', 'write'],
                value: initialValue,
                descriptors: <BluetoothGattDescriptor>[
                  BluetoothGattDescriptor(
                    uuid: userDescriptionUuid,
                    characteristicUuid: characteristicUuid,
                    value: Uint8List.fromList(utf8.encode('iOS Cross Test')),
                  ),
                ],
              ),
            ],
          ),
        ]);

        await plugin.startAdvertising(
          advertisementData: const BluetoothAdvertisementData(
            localName: 'Flutter iOS BLE',
            serviceUuids: <String>[serviceUuid],
            includeDeviceName: true,
          ),
          settings: const BluetoothAdvertisingSettings(
            mode: BluetoothAdvertisingMode.lowLatency,
            txPowerLevel: BluetoothTxPowerLevel.high,
            connectable: true,
          ),
        );
        await advertising.future.timeout(const Duration(seconds: 15));

        // ignore: avoid_print
        print('CROSS_READY service=$serviceUuid runId=$runId');
        // CoreBluetooth has no central-connection callback for CBPeripheralManager.
        // A subscription is the first observable confirmation that the Web
        // central connected and configured notifications.
        await subscribed.future.timeout(const Duration(minutes: 5));

        await plugin.updateLocalCharacteristicValue(
          serviceUuid: serviceUuid,
          characteristicUuid: characteristicUuid,
          value: initialValue,
        );
        expect(
          await plugin.notifyGattServerCharacteristic(
            serviceUuid: serviceUuid,
            characteristicUuid: characteristicUuid,
            value: notifyValue,
          ),
          isTrue,
        );

        // ignore: avoid_print
        print('CROSS_NOTIFIED value=${utf8.decode(notifyValue)}');
        await writesReceived.future.timeout(const Duration(minutes: 2));
        expect(writes, containsAll(<String>{'WEB_WITH', 'WEB_NO_RSP'}));
        // ignore: avoid_print
        print('CROSS_RESULT=PASS writes=${writes.join(',')}');
      } finally {
        await plugin.stopAdvertising();
        await plugin.clearGattServerServices();
        await eventSubscription.cancel();
        await advertisingSubscription.cancel();
      }
    },
    skip: !_runManualCrossPlatformTest,
  );
}
