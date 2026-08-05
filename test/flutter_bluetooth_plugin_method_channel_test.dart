import 'package:flutter_bluetooth_plugin/flutter_bluetooth_plugin_models.dart';
import 'package:flutter_bluetooth_plugin/flutter_bluetooth_plugin_method_channel.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  MethodChannelFlutterBluetoothPlugin platform =
      MethodChannelFlutterBluetoothPlugin();
  const MethodChannel channel = MethodChannel('flutter_bluetooth_plugin');

  setUp(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (MethodCall methodCall) async {
      return '42';
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  test('getPlatformVersion', () async {
    expect(await platform.getPlatformVersion(), '42');
  });

  test('readCharacteristic returns typed byte data', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (MethodCall methodCall) async {
      expect(methodCall.method, 'readCharacteristic');
      return Uint8List.fromList(<int>[1, 2, 3]);
    });

    final value = await platform.readCharacteristic(
      deviceId: 'device-1',
      serviceUuid: '0000fff0-0000-1000-8000-00805f9b34fb',
      characteristicUuid: '0000fff1-0000-1000-8000-00805f9b34fb',
    );

    expect(value, isA<Uint8List>());
    expect(value, <int>[1, 2, 3]);
  });

  test('readCharacteristic rejects generic integer lists', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (MethodCall methodCall) async {
      return <int>[0, 127, 255];
    });

    await expectLater(
      platform.readCharacteristic(
        deviceId: 'device-1',
        serviceUuid: 'service',
        characteristicUuid: 'characteristic',
      ),
      throwsFormatException,
    );

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
            channel, (MethodCall methodCall) async => null);
    await expectLater(
      platform.readCharacteristic(
        deviceId: 'device-1',
        serviceUuid: 'service',
        characteristicUuid: 'characteristic',
      ),
      throwsFormatException,
    );
  });

  test('scalar responses require exact wire types', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (MethodCall methodCall) async {
      switch (methodCall.method) {
        case 'isSupported':
          return 1;
        case 'getPlatformVersion':
          return 42;
        case 'readRssi':
          return -50.0;
      }
      return null;
    });

    await expectLater(platform.isSupported(), throwsFormatException);
    await expectLater(platform.getPlatformVersion(), throwsFormatException);
    await expectLater(platform.readRssi('device-1'), throwsFormatException);
  });

  test('required scalar and collection responses reject null', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
      channel,
      (MethodCall methodCall) async => null,
    );

    await expectLater(platform.isSupported(), throwsFormatException);
    await expectLater(platform.getAdapterState(), throwsFormatException);
    await expectLater(platform.getAdapterInfo(), throwsFormatException);
    await expectLater(platform.getBondedDevices(), throwsFormatException);
    await expectLater(platform.checkPermissions(), throwsFormatException);
  });

  test('map responses require String keys', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (MethodCall methodCall) async {
      return <Object?, Object?>{1: true};
    });

    await expectLater(platform.getAdapterInfo(), throwsFormatException);
  });

  test('write byte payloads use Uint8List on the wire', () async {
    final input = Uint8List.fromList(<int>[1, 2, 3]);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (MethodCall methodCall) async {
      expect(methodCall.method, 'writeCharacteristic');
      final arguments = Map<Object?, Object?>.from(
        methodCall.arguments as Map<Object?, Object?>,
      );
      expect(arguments['value'], isA<Uint8List>());
      expect(arguments['value'], <int>[1, 2, 3]);
      return null;
    });

    await platform.writeCharacteristic(
      deviceId: 'device-1',
      serviceUuid: 'service',
      characteristicUuid: 'characteristic',
      value: input,
      writeType: BluetoothWriteType.withoutResponse,
    );
  });

  test('invalid arguments fail before invoking the native method', () async {
    var invocationCount = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (MethodCall methodCall) async {
      invocationCount += 1;
      return null;
    });

    await expectLater(platform.connect('   '), throwsArgumentError);
    await expectLater(
      platform.startScan(timeout: Duration.zero),
      throwsArgumentError,
    );
    await expectLater(platform.requestMtu('device-1', 22), throwsRangeError);
    expect(invocationCount, 0);
  });

  test('Web Bluetooth UUID aliases pass common validation', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
            channel, (MethodCall methodCall) async => null);

    await platform.startScan(
      serviceUuids: const <String>['battery_service'],
    );
    await platform.writeCharacteristic(
      deviceId: 'device-1',
      serviceUuid: 'battery_service',
      characteristicUuid: 'battery_level',
      value: Uint8List(0),
    );
  });
}
