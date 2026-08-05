import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

void main() {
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

    expect(modelSource, contains("'type': deviceType.name"));
  });

  test('Apple implementations guard asynchronous CoreBluetooth operations', () {
    for (final path in <String>[
      'ios/flutter_bluetooth_plugin/Sources/flutter_bluetooth_plugin/FlutterBluetoothPlugin.swift',
      'macos/flutter_bluetooth_plugin/Sources/flutter_bluetooth_plugin/FlutterBluetoothPlugin.swift',
    ]) {
      final source = File(path).readAsStringSync();

      expect(source, contains('private func withPoweredOnPeripheral('));
      expect(source, contains('pendingPeripheralStateActions.append'));
      expect(source, contains('runPendingPeripheralStateActions()'));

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
