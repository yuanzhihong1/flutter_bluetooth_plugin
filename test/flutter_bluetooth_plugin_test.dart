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
  });
}
