import 'dart:typed_data';

import 'package:flutter_bluetooth_plugin/flutter_bluetooth_plugin.dart';
import 'package:flutter_bluetooth_plugin/flutter_bluetooth_plugin_method_channel.dart';
import 'package:flutter_bluetooth_plugin/flutter_bluetooth_plugin_platform_interface.dart';
import 'package:flutter_test/flutter_test.dart';

class MockFlutterBluetoothPluginPlatform
    extends FlutterBluetoothPluginPlatform {
  bool? notificationEnabled;

  @override
  Future<String?> getPlatformVersion() => Future<String>.value('42');

  @override
  Stream<BluetoothAdapterState> get adapterStateChanges =>
      Stream<BluetoothAdapterState>.value(BluetoothAdapterState.poweredOn);

  @override
  Stream<BluetoothScanEvent> get scanEvents => Stream<BluetoothScanEvent>.value(
        const BluetoothScanStateEvent(state: BluetoothScanState.started),
      );

  @override
  Future<void> setCharacteristicNotificationsEnabled({
    required String deviceId,
    required String serviceUuid,
    required String characteristicUuid,
    required bool enabled,
  }) async {
    notificationEnabled = enabled;
  }
}

void main() {
  final FlutterBluetoothPluginPlatform initialPlatform =
      FlutterBluetoothPluginPlatform.instance;

  tearDown(() {
    FlutterBluetoothPluginPlatform.instance = initialPlatform;
  });

  test('$MethodChannelFlutterBluetoothPlugin is the default instance', () {
    expect(
      initialPlatform,
      isInstanceOf<MethodChannelFlutterBluetoothPlugin>(),
    );
  });

  test('getPlatformVersion', () async {
    const flutterBluetoothPlugin = FlutterBluetoothPlugin();
    final fakePlatform = MockFlutterBluetoothPluginPlatform();
    FlutterBluetoothPluginPlatform.instance = fakePlatform;

    expect(await flutterBluetoothPlugin.getPlatformVersion(), '42');
  });

  test('public facade delegates through the corrected platform API', () async {
    const flutterBluetoothPlugin = FlutterBluetoothPlugin();
    final fakePlatform = MockFlutterBluetoothPluginPlatform();
    FlutterBluetoothPluginPlatform.instance = fakePlatform;

    expect(
      await flutterBluetoothPlugin.adapterStateChanges.first,
      BluetoothAdapterState.poweredOn,
    );
    expect(
      await flutterBluetoothPlugin.scanEvents.first,
      isA<BluetoothScanStateEvent>(),
    );
    await flutterBluetoothPlugin.setCharacteristicNotificationsEnabled(
      deviceId: 'device-1',
      serviceUuid: 'service',
      characteristicUuid: 'characteristic',
      enabled: true,
    );
    expect(fakePlatform.notificationEnabled, isTrue);
  });

  test('public facade rejects universally invalid arguments', () {
    const flutterBluetoothPlugin = FlutterBluetoothPlugin();

    expect(
      () => flutterBluetoothPlugin.getDevice('   '),
      throwsArgumentError,
    );
    expect(
      () => flutterBluetoothPlugin.startScan(timeout: Duration.zero),
      throwsArgumentError,
    );
    expect(
      () => flutterBluetoothPlugin.requestMtu('device-1', 518),
      throwsRangeError,
    );
    expect(
      () => flutterBluetoothPlugin.writeCharacteristic(
        deviceId: 'device-1',
        serviceUuid: 'service',
        characteristicUuid: 'characteristic',
        value: Uint8List(513),
      ),
      throwsRangeError,
    );
  });

  test('local GATT hierarchy identifiers must match their parents', () {
    const flutterBluetoothPlugin = FlutterBluetoothPlugin();
    final mismatchedService = BluetoothGattService(
      uuid: 'service-a',
      characteristics: <BluetoothGattCharacteristic>[
        BluetoothGattCharacteristic(
          uuid: 'characteristic-a',
          serviceUuid: 'service-b',
        ),
      ],
    );
    final mismatchedDescriptor = BluetoothGattService(
      uuid: 'service-a',
      characteristics: <BluetoothGattCharacteristic>[
        BluetoothGattCharacteristic(
          uuid: 'characteristic-a',
          serviceUuid: 'SERVICE-A',
          descriptors: <BluetoothGattDescriptor>[
            BluetoothGattDescriptor(
              uuid: 'descriptor-a',
              characteristicUuid: 'characteristic-b',
            ),
          ],
        ),
      ],
    );

    expect(
      () => flutterBluetoothPlugin.setGattServerServices(
        <BluetoothGattService>[mismatchedService],
      ),
      throwsArgumentError,
    );
    expect(
      () => flutterBluetoothPlugin.setGattServerServices(
        <BluetoothGattService>[mismatchedDescriptor],
      ),
      throwsArgumentError,
    );
  });

  test('local GATT hierarchy UUIDs are unique within their scope', () {
    const flutterBluetoothPlugin = FlutterBluetoothPlugin();

    expect(
      () => flutterBluetoothPlugin.setGattServerServices(
        const <BluetoothGattService>[
          BluetoothGattService(uuid: 'service-a'),
          BluetoothGattService(uuid: 'SERVICE-A'),
        ],
      ),
      throwsArgumentError,
    );

    expect(
      () => flutterBluetoothPlugin.setGattServerServices(
        <BluetoothGattService>[
          BluetoothGattService(
            uuid: 'service-a',
            characteristics: <BluetoothGattCharacteristic>[
              BluetoothGattCharacteristic(
                uuid: 'characteristic-a',
                serviceUuid: 'service-a',
              ),
              BluetoothGattCharacteristic(
                uuid: 'CHARACTERISTIC-A',
                serviceUuid: 'SERVICE-A',
              ),
            ],
          ),
        ],
      ),
      throwsArgumentError,
    );

    expect(
      () => flutterBluetoothPlugin.setGattServerServices(
        <BluetoothGattService>[
          BluetoothGattService(
            uuid: 'service-a',
            characteristics: <BluetoothGattCharacteristic>[
              BluetoothGattCharacteristic(
                uuid: 'characteristic-a',
                serviceUuid: 'service-a',
                descriptors: <BluetoothGattDescriptor>[
                  BluetoothGattDescriptor(uuid: 'descriptor-a'),
                  BluetoothGattDescriptor(uuid: 'DESCRIPTOR-A'),
                ],
              ),
            ],
          ),
        ],
      ),
      throwsArgumentError,
    );

    expect(
      () => flutterBluetoothPlugin.setGattServerServices(
        const <BluetoothGattService>[
          BluetoothGattService(uuid: '180D'),
          BluetoothGattService(
            uuid: '0000180d-0000-1000-8000-00805f9b34fb',
          ),
        ],
      ),
      throwsArgumentError,
    );
  });

  test('local GATT UUIDs and ATT values are validated before native calls', () {
    const flutterBluetoothPlugin = FlutterBluetoothPlugin();

    expect(
      () => flutterBluetoothPlugin.setGattServerServices(
        const <BluetoothGattService>[
          BluetoothGattService(uuid: 'not-a-uuid'),
        ],
      ),
      throwsArgumentError,
    );
    expect(
      () => flutterBluetoothPlugin.setGattServerServices(
        const <BluetoothGattService>[
          BluetoothGattService(uuid: '18-0D'),
        ],
      ),
      throwsArgumentError,
    );
    expect(
      () => flutterBluetoothPlugin.setGattServerServices(
        <BluetoothGattService>[
          BluetoothGattService(
            uuid: '0000fff0-0000-1000-8000-00805f9b34fb',
            characteristics: <BluetoothGattCharacteristic>[
              BluetoothGattCharacteristic(
                uuid: '0000fff1-0000-1000-8000-00805f9b34fb',
                serviceUuid: '0000fff0-0000-1000-8000-00805f9b34fb',
                value: Uint8List(513),
              ),
            ],
          ),
        ],
      ),
      throwsRangeError,
    );
    expect(
      () => flutterBluetoothPlugin.setGattServerServices(
        const <BluetoothGattService>[
          BluetoothGattService(
            uuid: '0000fff0-0000-1000-8000-00805f9b34fb',
            includedServices: <String>[
              '0000fff2-0000-1000-8000-00805f9b34fb',
            ],
          ),
          BluetoothGattService(
            uuid: '0000fff2-0000-1000-8000-00805f9b34fb',
            includedServices: <String>[
              '0000fff0-0000-1000-8000-00805f9b34fb',
            ],
          ),
        ],
      ),
      throwsArgumentError,
    );
  });
}
