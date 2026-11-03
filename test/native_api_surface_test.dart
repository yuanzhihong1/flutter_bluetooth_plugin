import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

void main() {
  test('Android plugin manifest scans without deriving physical location', () {
    final manifest = File(
      'android/src/main/AndroidManifest.xml',
    ).readAsStringSync();

    expect(
      manifest,
      contains(
        'android:name="android.permission.BLUETOOTH_SCAN"\n'
        '    android:usesPermissionFlags="neverForLocation"',
      ),
    );
  });

  test('native implementations dispatch every MethodChannel API', () {
    final methods = _methodChannelApiNames();
    expect(methods, isNotEmpty);

    for (final path in <String>[
      'ios/flutter_bluetooth_plugin/Sources/flutter_bluetooth_plugin/FlutterBluetoothPlugin.swift',
      'macos/flutter_bluetooth_plugin/Sources/flutter_bluetooth_plugin/FlutterBluetoothPlugin.swift',
    ]) {
      final source = File(path).readAsStringSync();
      for (final method in methods) {
        final block = _swiftCaseBlock(source, method);
        expect(block, isNotNull, reason: '$path is missing $method');
        expect(
          block,
          isNot(contains('FlutterMethodNotImplemented')),
          reason: '$path returns FlutterMethodNotImplemented for $method',
        );
      }
    }

    _expectDispatchCoverage(
      methods: methods,
      path:
          'android/src/main/kotlin/com/yuanzhihong/flutter_bluetooth_plugin/FlutterBluetoothPlugin.kt',
      dispatchPattern: RegExp(r'^\s*"([^"]+)"\s*->', multiLine: true),
      notImplementedPattern: RegExp(r'\bresult\.notImplemented\(\)'),
    );
    final androidSource = File(
      'android/src/main/kotlin/com/yuanzhihong/flutter_bluetooth_plugin/FlutterBluetoothPlugin.kt',
    ).readAsStringSync();
    expect(androidSource, contains('device.safeType()'));
    expect(androidSource, contains('device.safeIsBonded()'));
    _expectDispatchCoverage(
      methods: methods,
      path: 'linux/flutter_bluetooth_plugin.cc',
      dispatchPattern: RegExp(
        r'strcmp\(method,\s*"([^"]+)"\)\s*==\s*0',
      ),
      notImplementedPattern: RegExp(
        r'fl_method_not_implemented_response_new\(\)',
      ),
    );
    _expectDispatchCoverage(
      methods: methods,
      path: 'windows/flutter_bluetooth_plugin.cpp',
      dispatchPattern: RegExp(r'method\s*==\s*"([^"]+)"'),
      notImplementedPattern: RegExp(r'\bresult->NotImplemented\(\)'),
    );
  });

  test('legacy Dart API declarations are removed', () {
    final source = Directory('lib')
        .listSync(recursive: true)
        .whereType<File>()
        .where((file) => file.path.endsWith('.dart'))
        .map((file) => file.readAsStringSync())
        .join('\n');

    expect(source, isNot(contains('@Deprecated')));

    final legacyDeclarations = <String, RegExp>{
      'adapterState': RegExp(r'\bget\s+adapterState\b'),
      'connectionState': RegExp(r'\bget\s+connectionState\b'),
      'setCharacteristicNotification': RegExp(
        r'\bFuture<void>\s+setCharacteristicNotification\s*\(',
      ),
      'characteristicValues': RegExp(r'\bget\s+characteristicValues\b'),
      'descriptorValues': RegExp(r'\bget\s+descriptorValues\b'),
      'bondState': RegExp(r'\bget\s+bondState\b'),
      'isPeripheralSupported': RegExp(
        r'\bFuture<bool>\s+isPeripheralSupported\s*\(',
      ),
      'advertisingState': RegExp(r'\bget\s+advertisingState\b'),
      'gattServerRequests': RegExp(r'\bget\s+gattServerRequests\b'),
      'classicConnectionState': RegExp(
        r'\bget\s+classicConnectionState\b',
      ),
      'classicData': RegExp(r'\bget\s+classicData\b'),
      'BluetoothCharacteristicValue': RegExp(
        r'\b(?:class|typedef)\s+BluetoothCharacteristicValue\b',
      ),
      'BluetoothDescriptorValue': RegExp(
        r'\b(?:class|typedef)\s+BluetoothDescriptorValue\b',
      ),
      'BluetoothGattServerRequest': RegExp(
        r'\b(?:class|typedef)\s+BluetoothGattServerRequest\b',
      ),
      'BluetoothGattServerEvent.event': RegExp(
        r'\bfinal\s+String\s+event\b',
      ),
      'BluetoothDevice.type': RegExp(r'\bfinal\s+String\?\s+type\b'),
    };

    for (final declaration in legacyDeclarations.entries) {
      expect(
        declaration.value.hasMatch(source),
        isFalse,
        reason: '${declaration.key} must not remain in the public Dart API',
      );
    }
  });

  test('corrected Dart API keeps the native wire contract stable', () {
    final methodChannelSource = File(
      'lib/flutter_bluetooth_plugin_method_channel.dart',
    ).readAsStringSync();
    final modelSource =
        File('lib/flutter_bluetooth_plugin_models.dart').readAsStringSync();

    for (final method in <String>[
      'setCharacteristicNotification',
      'isPeripheralSupported',
    ]) {
      expect(methodChannelSource, contains("'$method'"));
    }

    for (final eventType in <String>[
      'adapterState',
      'scanState',
      'scanResult',
      'scanError',
      'connectionState',
      'characteristicValue',
      'descriptorValue',
      'bondState',
      'advertisingState',
      'gattServerRequest',
      'classicConnection',
      'classicData',
    ]) {
      expect(
        methodChannelSource,
        contains("event['type'] == '$eventType'"),
      );
    }

    expect(
      methodChannelSource,
      contains('Stream<BluetoothScanEvent> get scanEvents'),
    );
    expect(methodChannelSource, contains('BluetoothScanEvent.fromMap'));
    expect(modelSource, contains("'type': deviceType.name"));
    expect(modelSource, contains('sealed class BluetoothScanEvent'));
  });

  test('Apple implementations guard asynchronous CoreBluetooth operations', () {
    for (final path in <String>[
      'ios/flutter_bluetooth_plugin/Sources/flutter_bluetooth_plugin/FlutterBluetoothPlugin.swift',
      'macos/flutter_bluetooth_plugin/Sources/flutter_bluetooth_plugin/FlutterBluetoothPlugin.swift',
    ]) {
      final source = File(path).readAsStringSync();

      expect(source, contains('private func withPoweredOnPeripheral('));
      expect(source, contains('private func withResolvedCentralManager('));
      expect(source, contains('manager.state == .unknown'));
      expect(source, contains('pendingCentralStateActions.append'));
      expect(source, contains('pendingPeripheralStateActions.append'));
      expect(source, contains('runPendingPeripheralStateActions()'));
      expect(source, contains('private func connectedPeripheral('));
      expect(source, contains('peripheral.canSendWriteWithoutResponse'));
      expect(source, contains('private func sendScanState('));
      expect(source, contains('permissionTimeout'));
      expect(source, contains('flushPermissionResults(force: true)'));
      expect(source, contains('pendingGattServiceResult'));
      expect(source, contains('private func canonicalBluetoothUuid('));
      expect(source, contains('private func bluetoothUuid('));
      expect(
          source, contains('wireIncludedServices(services, nativeServices)'));
      expect(source,
          contains('didDiscoverIncludedServicesFor service: CBService'));
      expect(
        source,
        contains(
            'CBMutableDescriptor asserts when User Description is not NSString'),
        reason:
            'Apple local User Description descriptors must be initialized with '
            'an NSString instead of Data.',
      );
      expect(source, contains('value = text as NSString'));
      expect(
        source,
        contains('"uuid": normalizedUuid(service.uuid.uuidString)'),
        reason: 'Apple service maps must return canonical lowercase UUIDs so '
            'cross-platform comparisons match Android and Web.',
      );
      expect(source,
          contains('"uuid": normalizedUuid(descriptor.uuid.uuidString)'));
      expect(
        source,
        contains('normalizedUuid(request.characteristic.uuid.uuidString)'),
      );
      expect(
        source,
        isNot(contains('CBMutableDescriptor(type: uuid, value: Data(bytes))')),
        reason:
            'Descriptor values must be converted to the type required by their '
            'standard Bluetooth UUID before constructing CBMutableDescriptor.',
      );
      expect(source, contains('if let uuid = value as? CBUUID'));
      expect(source, isNot(contains('CBUUID(string: rhs)')));
      expect(source, isNot(contains('CBUUID(string: map[')));
      expect(
          source,
          contains(
              'peripheralManager(_ peripheral: CBPeripheralManager, didAdd service: CBService'));

      final connect = _swiftFunctionBlock(source, 'connect');
      expect(connect, isNotNull, reason: '$path is missing connect');
      expect(
        connect,
        contains('if let timeoutMs = timeoutMs, timeoutMs > 0 {'),
        reason: '$path must not impose a timeout when Dart passes null',
      );

      for (final operation in <String>[
        'discoverServices',
        'readCharacteristic',
        'writeCharacteristic',
        'setCharacteristicNotification',
        'readDescriptor',
        'writeDescriptor',
        'readRssi',
      ]) {
        expect(
          source,
          contains('scheduleOperationTimeout("$operation"'),
          reason: '$path must bound pending $operation operations',
        );
        expect(
          source,
          contains('cancelOperationTimeout("$operation"'),
          reason: '$path must clear the $operation timeout on completion',
        );
      }

      final localCharacteristic = _swiftFunctionBlock(
        source,
        'localCharacteristic',
      );
      expect(
        localCharacteristic,
        contains('value: nil'),
        reason: '$path local characteristics must remain dynamically writable',
      );
      expect(
        localCharacteristic,
        contains('localCharacteristicValues[key] = value'),
        reason: '$path must keep the initial value in the plugin-side cache',
      );
    }
  });

  test('Web implementation exposes scan lifecycle and normalizes UUID aliases',
      () {
    final source =
        File('lib/flutter_bluetooth_plugin_web.dart').readAsStringSync();

    expect(source, contains('StreamController<BluetoothScanStateEvent>'));
    expect(source, contains('StreamController<BluetoothScanEvent>'));
    expect(source, contains('Stream<BluetoothScanEvent> get scanEvents'));
    expect(source,
        contains('Stream<BluetoothScanStateEvent> get scanStateChanges'));
    expect(source, contains('bool _chooserInFlight = false;'));
    expect(source, contains('A Web Bluetooth device chooser is already open.'));
    expect(
        source,
        contains(
            '_finishScan(_scanSessionId, reason: BluetoothScanStopReason.cancelled)'));
    expect(
        source, contains('final cancelled = _isChooserCancellation(message)'));
    expect(source, contains('String _normalizeBluetoothUuid(String uuid)'));
    expect(source, contains("compact.padLeft(8, '0')"));
    expect(source, contains('-0000-1000-8000-00805f9b34fb'));
    expect(source, contains('_normalizeBluetoothUuid(serviceUuid)'));
    expect(source, contains('_normalizeBluetoothUuid(characteristicUuid)'));
    expect(source, contains('_normalizeBluetoothUuid(descriptorUuid)'));

    final startScan = source.indexOf('Future<void> startScan(');
    final requestDevice = source.indexOf('.requestDevice(', startScan);
    final availabilityCheck =
        source.indexOf('await getAdapterState()', startScan);
    expect(startScan, isNonNegative);
    expect(requestDevice, greaterThan(startScan));
    expect(
      availabilityCheck == -1 || availabilityCheck > requestDevice,
      isTrue,
      reason:
          'startScan must enter requestDevice before awaiting availability so '
          'the browser keeps transient user activation.',
    );
    expect(
      source,
      contains('filters: serviceUuids\n          .map('),
      reason: 'Each service UUID must be a separate OR filter.',
    );
    expect(
      source,
      contains('reason: BluetoothScanStopReason.adapterOff'),
      reason: 'Availability loss must terminate the local chooser session.',
    );
    expect(
      source,
      isNot(contains('_scanTimeoutTimer')),
      reason: 'Web must not end the local chooser session on a timer because '
          'requestDevice() cannot be cancelled and its eventual selection '
          'would be discarded.',
    );
    expect(source, contains("'timeoutIgnored': timeout != null"));
  });

  test('Android connected-device lookup follows BluetoothManager semantics',
      () {
    final source = File(
      'android/src/main/kotlin/com/yuanzhihong/flutter_bluetooth_plugin/FlutterBluetoothPlugin.kt',
    ).readAsStringSync();

    expect(
      source,
      contains(
          'stringListArgument(call, "serviceUuids").forEach(::normalizeUuid)'),
    );
    expect(source, isNot(contains('gatts[device.address]?.services')));
    expect(source, contains('runCatching { adapter?.address }'));
    expect(source, contains('private fun wireIncludedServices('));
    expect(source, contains('orderServicesByIncludedDependency'));
    expect(
      source,
      contains('Android does not synthesize the Client Characteristic'),
      reason:
          'Android local notify/indicate characteristics must expose a CCCD '
          'or central devices cannot subscribe.',
    );
    expect(
        source,
        contains(
            'if (supportsSubscriptions && CCCD_UUID !in descriptorUuids)'));
    expect(source, isNot(contains('sendClassicConnection("",')));
    expect(source, contains('markPermissionsRequested(permissions)'));
    expect(source, contains('PERMISSION_PREFERENCES'));
    expect(source, contains('"notDetermined"'));
    expect(source, contains('"permanentlyDenied"'));
    expect(source, contains('Manifest.permission.BLUETOOTH_SCAN'));
    expect(source, contains('Manifest.permission.BLUETOOTH_CONNECT'));
    expect(source, contains('Manifest.permission.BLUETOOTH_ADVERTISE'));
    expect(source, contains('applicableRuntimePermissions()'));
    expect(source, contains('ACTION_APPLICATION_DETAILS_SETTINGS'));
  });
}

void _expectDispatchCoverage({
  required Set<String> methods,
  required String path,
  required RegExp dispatchPattern,
  required RegExp notImplementedPattern,
}) {
  final source = File(path).readAsStringSync();
  final dispatchedMethods = dispatchPattern
      .allMatches(source)
      .map((match) => match.group(1)!)
      .toSet();

  expect(
    dispatchedMethods,
    containsAll(methods),
    reason: '$path is missing: ${methods.difference(dispatchedMethods)}',
  );
  expect(
    notImplementedPattern.allMatches(source),
    hasLength(1),
    reason: '$path must reserve NotImplemented for the unknown-method fallback',
  );
}

Set<String> _methodChannelApiNames() {
  final source = File('lib/flutter_bluetooth_plugin_method_channel.dart')
      .readAsStringSync();
  final pattern = RegExp(
    r"methodChannel\s*\.\s*invoke(?:Method|ListMethod|MapMethod)"
    r"(?:<[^>]+>)?\(\s*'([^']+)'",
    multiLine: true,
    dotAll: true,
  );
  return pattern.allMatches(source).map((match) => match.group(1)!).toSet();
}

String? _swiftCaseBlock(String source, String method) {
  final lines = source.split('\n');
  final start = lines.indexWhere((line) {
    return line.trimLeft().startsWith('case ') && line.contains('"$method"');
  });
  if (start == -1) {
    return null;
  }

  var end = lines.length;
  for (var index = start + 1; index < lines.length; index += 1) {
    final trimmed = lines[index].trimLeft();
    if (trimmed.startsWith('case ') || trimmed.startsWith('default:')) {
      end = index;
      break;
    }
  }
  return lines.sublist(start, end).join('\n');
}

String? _swiftFunctionBlock(String source, String name) {
  final signature = RegExp(
    'private\\s+func\\s+$name\\s*\\(',
    multiLine: true,
  ).firstMatch(source);
  if (signature == null) {
    return null;
  }

  final start = source.indexOf('{', signature.start);
  if (start == -1) {
    return null;
  }

  var depth = 0;
  for (var index = start; index < source.length; index += 1) {
    if (source[index] == '{') {
      depth += 1;
    } else if (source[index] == '}') {
      depth -= 1;
      if (depth == 0) {
        return source.substring(signature.start, index + 1);
      }
    }
  }
  return null;
}
