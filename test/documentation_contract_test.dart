import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

void main() {
  test('README files document every public facade method', () {
    final facade = File('lib/flutter_bluetooth_plugin.dart').readAsStringSync();
    final methods = _publicFacadeMethods(facade);

    expect(methods.length, greaterThan(50));
    expect(methods, contains('scanEvents'));
    expect(methods, contains('setGattServerServices'));
    expect(methods, contains('connectClassic'));

    for (final readmePath in <String>['README.md', 'README.zh-CN.md']) {
      final readme = File(readmePath).readAsStringSync();
      for (final method in methods) {
        expect(
          readme,
          contains('`$method'),
          reason: '$readmePath must document the public API `$method`.',
        );
      }
    }
  });

  test('README files document every public model type and conversion helper',
      () {
    final models = File(
      'lib/flutter_bluetooth_plugin_models.dart',
    ).readAsStringSync();
    final symbols = <String>{
      ..._publicTypeNames(models),
      ..._conversionHelpers(models),
    };

    expect(symbols.length, greaterThan(25));
    expect(symbols, contains('BluetoothGattServerEventType'));
    expect(symbols, contains('bluetoothDeviceTypeFromString'));

    for (final readmePath in <String>['README.md', 'README.zh-CN.md']) {
      final readme = File(readmePath).readAsStringSync();
      for (final symbol in symbols) {
        expect(
          readme,
          contains('`$symbol'),
          reason: '$readmePath must document the public symbol `$symbol`.',
        );
      }
    }
  });

  test('README files use the unified scan event API', () {
    for (final readmePath in <String>['README.md', 'README.zh-CN.md']) {
      final readme = File(readmePath).readAsStringSync();
      expect(readme, contains('scanEvents.listen'));
      expect(readme, contains('BluetoothScanResultEvent'));
      expect(readme, contains('BluetoothScanStateEvent'));
      expect(readme, contains('BluetoothScanErrorEvent'));
    }
  });
}

Iterable<String> _publicFacadeMethods(String source) sync* {
  final declaration = RegExp(
    r'^  (?:Future|Stream|bool|void|int|String|Map|List)[^\n]*?\s(?:get\s+)?([A-Za-z_]\w*)\s*(?:\(|=>)',
    multiLine: true,
  );
  for (final match in declaration.allMatches(source)) {
    yield match.group(1)!;
  }
}

Iterable<String> _publicTypeNames(String source) sync* {
  final declaration = RegExp(
    r'^(?:abstract\s+)?(?:class|enum)\s+([A-Za-z_]\w*)',
    multiLine: true,
  );
  for (final match in declaration.allMatches(source)) {
    yield match.group(1)!;
  }
}

Iterable<String> _conversionHelpers(String source) sync* {
  final declaration = RegExp(
    r'^[A-Za-z_]\w*(?:<[^>\n]+>)?\s+(bluetooth[A-Za-z_]\w*FromString)\s*\(',
    multiLine: true,
  );
  for (final match in declaration.allMatches(source)) {
    yield match.group(1)!;
  }
}
