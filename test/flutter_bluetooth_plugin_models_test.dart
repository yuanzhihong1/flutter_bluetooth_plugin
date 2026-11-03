import 'dart:typed_data';

import 'package:flutter_bluetooth_plugin/flutter_bluetooth_plugin_models.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('bool wire fields accept only bool values', () {
    final result = BluetoothScanResult.fromMap(<String, dynamic>{
      'device': <String, dynamic>{
        'id': 'device-1',
        'isConnected': true,
        'isBonded': false,
      },
      'rssi': -61,
      'isConnectable': true,
    });

    expect(result.device.isConnected, isTrue);
    expect(result.device.isBonded, isFalse);
    expect(result.isConnectable, isTrue);
    expect(
      () => BluetoothScanResult.fromMap(<String, dynamic>{
        'device': <String, dynamic>{
          'id': 'device-1',
          'isConnected': 1,
        },
        'rssi': -61,
      }),
      throwsFormatException,
    );
    expect(
      () => BluetoothGattService.fromMap(<String, dynamic>{
        'uuid': 'service',
        'isPrimary': 0,
      }),
      throwsFormatException,
    );
    expect(
      () => BluetoothAdapterInfo.fromMap(<String, dynamic>{
        'isSupported': 'true',
      }),
      throwsFormatException,
    );
  });

  test('Bluetooth byte payload fields use Uint8List', () {
    final scanResult = BluetoothScanResult.fromMap(<String, dynamic>{
      'device': <String, dynamic>{'id': 'device-1'},
      'rssi': -55,
      'manufacturerData': <String, Object>{
        '76': Uint8List.fromList(<int>[1, 2, 3]),
      },
      'serviceData': <String, Object>{
        '0000fff0-0000-1000-8000-00805f9b34fb': Uint8List.fromList(<int>[4, 5]),
      },
    });

    expect(scanResult.manufacturerData[76], isA<Uint8List>());
    expect(scanResult.manufacturerData[76], <int>[1, 2, 3]);
    expect(
      scanResult.serviceData['0000fff0-0000-1000-8000-00805f9b34fb'],
      isA<Uint8List>(),
    );
    expect(
      scanResult.serviceData['0000fff0-0000-1000-8000-00805f9b34fb'],
      <int>[4, 5],
    );

    final characteristic = BluetoothGattCharacteristic.fromMap(
      <String, dynamic>{
        'uuid': '0000fff1-0000-1000-8000-00805f9b34fb',
        'serviceUuid': '0000fff0-0000-1000-8000-00805f9b34fb',
        'value': ByteData.sublistView(Uint8List.fromList(<int>[6, 7])),
      },
    );

    expect(characteristic.value, isA<Uint8List>());
    expect(characteristic.value, <int>[6, 7]);
  });

  test('byte payload decoder accepts typed platform formats', () {
    final typedValues = <Object>[
      Uint8List.fromList(<int>[1, 2, 255]),
      Uint8ClampedList.fromList(<int>[1, 2, 255]),
      ByteData.sublistView(Uint8List.fromList(<int>[1, 2, 255])),
      Uint8List.fromList(<int>[1, 2, 255]).buffer,
    ];

    for (final value in typedValues) {
      final event = BluetoothCharacteristicValueEvent.fromMap(
        <String, dynamic>{
          'deviceId': 'device-1',
          'serviceUuid': 'service',
          'characteristicUuid': 'characteristic',
          'value': value,
        },
      );
      expect(event.value, isA<Uint8List>());
      expect(event.value, <int>[1, 2, 255]);
    }

    final fromSignedView = BluetoothClassicDataEvent.fromMap(
      <String, dynamic>{
        'deviceId': 'device-1',
        'value': Int8List.fromList(<int>[-1, 0, 127]),
      },
    );

    expect(fromSignedView.value, <int>[255, 0, 127]);
  });

  test('generic and invalid byte payloads throw FormatException', () {
    BluetoothClassicDataEvent decode(Object? value) {
      return BluetoothClassicDataEvent.fromMap(<String, dynamic>{
        'deviceId': 'device-1',
        'value': value,
      });
    }

    expect(() => decode(<int>[0, 127, 255]), throwsFormatException);
    expect(() => decode(<int>[-1]), throwsFormatException);
    expect(() => decode(<int>[256]), throwsFormatException);
    expect(() => decode(<num>[1.5]), throwsFormatException);
    expect(() => decode(null), throwsFormatException);
    expect(() => decode('not bytes'), throwsFormatException);
  });

  test('integer wire fields accept only int values', () {
    expect(
      () => BluetoothRssiEvent.fromMap(<String, dynamic>{
        'deviceId': 'device-1',
        'rssi': -50.5,
      }),
      throwsFormatException,
    );
    expect(
      () => BluetoothRssiEvent.fromMap(<String, dynamic>{
        'deviceId': 'device-1',
        'rssi': '-50',
      }),
      throwsFormatException,
    );
  });

  test('BluetoothDevice requires a non-empty platform identifier', () {
    expect(
      () => BluetoothDevice.fromMap(<String, dynamic>{}),
      throwsFormatException,
    );
    expect(
      () => BluetoothDevice.fromMap(<String, dynamic>{'id': '   '}),
      throwsFormatException,
    );
    expect(
      () => BluetoothDevice.fromMap(<String, dynamic>{'id': 1}),
      throwsFormatException,
    );
    expect(
      () => BluetoothDevice.fromMap(<String, dynamic>{
        'id': 'device-1',
        'name': 1,
      }),
      throwsFormatException,
    );
  });

  test('manufacturer data requires decimal String keys', () {
    final result = BluetoothScanResult.fromMap(<String, dynamic>{
      'device': <String, dynamic>{'id': 'device-1'},
      'rssi': -60,
      'manufacturerData': <String, Object?>{
        '76': Uint8List.fromList(<int>[1, 2]),
      },
    });

    expect(result.manufacturerData[76], <int>[1, 2]);
    expect(
      () => BluetoothScanResult.fromMap(<String, dynamic>{
        'device': <String, dynamic>{'id': 'device-1'},
        'rssi': -60,
        'manufacturerData': <Object?, Object?>{
          76: Uint8List.fromList(<int>[1, 2]),
        },
      }),
      throwsFormatException,
    );
    expect(
      () => BluetoothScanResult.fromMap(<String, dynamic>{
        'device': <String, dynamic>{'id': 'device-1'},
        'rssi': -60,
        'manufacturerData': <String, Object?>{
          'invalid': Uint8List.fromList(<int>[1]),
        },
      }),
      throwsFormatException,
    );
  });

  test('wire enum names accept case and separator differences', () {
    expect(
      bluetoothAdapterStateFromString('POWERED_ON'),
      BluetoothAdapterState.poweredOn,
    );
    expect(
      bluetoothPermissionStatusFromString('not-determined'),
      BluetoothPermissionStatus.notDetermined,
    );
    expect(bluetoothPhyFromString('LE_CODED'), BluetoothPhy.leCoded);
    expect(
      () => BluetoothAdapterInfo.fromMap(<String, dynamic>{'state': 1}),
      throwsFormatException,
    );
  });

  test('required wire fields cannot be omitted', () {
    expect(
      () => BluetoothScanResult.fromMap(<String, dynamic>{
        'device': <String, dynamic>{'id': 'device-1'},
      }),
      throwsFormatException,
    );
    expect(
      () => BluetoothConnectionStateEvent.fromMap(<String, dynamic>{
        'deviceId': 'device-1',
      }),
      throwsFormatException,
    );
    expect(
      () => BluetoothAdapterInfo.fromMap(<String, dynamic>{
        'state': 'poweredOn',
      }),
      throwsFormatException,
    );
    expect(
      () => BluetoothAdvertisingStateEvent.fromMap(<String, dynamic>{}),
      throwsFormatException,
    );
  });

  test('nested GATT collections require list wire values', () {
    expect(
      () => BluetoothGattService.fromMap(<String, dynamic>{
        'uuid': 'service',
        'characteristics': <String, dynamic>{},
      }),
      throwsFormatException,
    );
    expect(
      () => BluetoothGattCharacteristic.fromMap(<String, dynamic>{
        'uuid': 'characteristic',
        'serviceUuid': 'service',
        'descriptors': 'invalid',
      }),
      throwsFormatException,
    );
  });

  test('BluetoothDevice uses a strong type and preserves the wire key', () {
    final device = BluetoothDevice.fromMap(<String, dynamic>{
      'id': 'device-1',
      'type': 'CLASSIC',
    });

    expect(device.deviceType, BluetoothDeviceType.classic);
    expect(device.toMap()['type'], 'classic');
    expect(device.toString(), contains('BluetoothDeviceType.classic'));
    expect(
      const BluetoothDevice(id: 'device-2').deviceType,
      BluetoothDeviceType.unknown,
    );
    expect(const BluetoothDevice(id: 'device-2').toMap()['type'], 'unknown');
  });

  test('BluetoothScanError requires an integer code', () {
    final error = BluetoothScanError.fromMap(<String, dynamic>{
      'code': 2,
      'message': 'registration failed',
    });

    expect(error.code, 2);
    expect(error.message, 'registration failed');
    expect(() => BluetoothScanError.fromMap(<String, dynamic>{}),
        throwsFormatException);
    expect(
      () => BluetoothScanError.fromMap(<String, dynamic>{'code': '2'}),
      throwsFormatException,
    );
    expect(
      () => BluetoothScanError.fromMap(<String, dynamic>{'code': 1.5}),
      throwsFormatException,
    );
  });

  test('BluetoothScanStateEvent decodes lifecycle and stop reason', () {
    final started = BluetoothScanStateEvent.fromMap(<String, dynamic>{
      'type': 'scanState',
      'state': 'started',
    });
    final stopped = BluetoothScanStateEvent.fromMap(<String, dynamic>{
      'type': 'scanState',
      'state': 'stopped',
      'reason': 'adapter_off',
      'message': 'Bluetooth was disabled',
    });

    expect(started.state, BluetoothScanState.started);
    expect(started.reason, isNull);
    expect(stopped.state, BluetoothScanState.stopped);
    expect(stopped.reason, BluetoothScanStopReason.adapterOff);
    expect(stopped.message, 'Bluetooth was disabled');
    expect(stopped.type, BluetoothScanEventType.state);
    expect(stopped.toMap()['type'], 'scanState');
    expect(stopped.toMap()['reason'], 'adapterOff');
    expect(
      () => BluetoothScanStateEvent.fromMap(<String, dynamic>{'state': 1}),
      throwsFormatException,
    );
  });

  test('BluetoothScanEvent dispatches typed scan events', () {
    final state = BluetoothScanEvent.fromMap(<String, dynamic>{
      'type': 'scan-state',
      'state': 'started',
    });
    final result = BluetoothScanEvent.fromMap(<String, dynamic>{
      'type': 'scan_result',
      'device': <String, dynamic>{'id': 'device-1'},
      'rssi': -61,
    });
    final error = BluetoothScanEvent.fromMap(<String, dynamic>{
      'type': 'scanError',
      'code': 2,
      'message': 'registration failed',
    });

    expect(state, isA<BluetoothScanStateEvent>());
    expect(result, isA<BluetoothScanResultEvent>());
    expect(error, isA<BluetoothScanErrorEvent>());
    expect((result as BluetoothScanResultEvent).result.device.id, 'device-1');
    expect((error as BluetoothScanErrorEvent).error.code, 2);
    expect(result.toMap()['type'], 'scanResult');
    expect(error.toMap()['type'], 'scanError');
    expect(
      () => BluetoothScanEvent.fromMap(<String, dynamic>{'type': 'adapter'}),
      throwsFormatException,
    );
  });

  test('GATT server event deviceId is optional but event is required', () {
    final serviceAdded = BluetoothGattServerEvent.fromMap(<String, dynamic>{
      'event': 'serviceAdded',
      'serviceUuid': 'service',
    });
    final characteristicRead =
        BluetoothGattServerEvent.fromMap(<String, dynamic>{
      'event': 'characteristicRead',
      'deviceId': 'device-1',
      'serviceUuid': 'service',
      'characteristicUuid': 'characteristic',
    });
    final connection = BluetoothGattServerEvent.fromMap(<String, dynamic>{
      'event': 'connectionState',
      'deviceId': 'device-1',
      'state': 'connected',
      'status': 0,
      'message': 'ready',
    });
    final unknown = BluetoothGattServerEvent.fromMap(<String, dynamic>{
      'event': 'futureEvent',
    });

    expect(serviceAdded.deviceId, isNull);
    expect(serviceAdded.type, BluetoothGattServerEventType.serviceAdded);
    expect(characteristicRead.deviceId, 'device-1');
    expect(
      characteristicRead.type,
      BluetoothGattServerEventType.characteristicRead,
    );
    expect(connection.connectionState, BluetoothConnectionState.connected);
    expect(connection.status, 0);
    expect(connection.message, 'ready');
    expect(unknown.type, BluetoothGattServerEventType.unknown);
    expect(unknown.raw['event'], 'futureEvent');
    expect(
      () => BluetoothGattServerEvent.fromMap(<String, dynamic>{}),
      throwsFormatException,
    );
    expect(
      () => BluetoothGattServerEvent.fromMap(<String, dynamic>{'event': 1}),
      throwsFormatException,
    );
  });

  test('advertisement models round-trip typed byte payloads', () {
    final original = BluetoothAdvertisementData(
      localName: 'sensor',
      includeDeviceName: true,
      serviceUuids: const <String>['service'],
      manufacturerData: <int, Uint8List>{
        76: Uint8List.fromList(<int>[1, 2]),
      },
      serviceData: <String, Uint8List>{
        'service': Uint8List.fromList(<int>[3, 4]),
      },
    );

    final decoded = BluetoothAdvertisementData.fromMap(original.toMap());

    expect(decoded.localName, 'sensor');
    expect(decoded.includeDeviceName, isTrue);
    expect(decoded.manufacturerData[76], isA<Uint8List>());
    expect(decoded.manufacturerData[76], <int>[1, 2]);
    expect(decoded.serviceData['service'], <int>[3, 4]);
  });
}
