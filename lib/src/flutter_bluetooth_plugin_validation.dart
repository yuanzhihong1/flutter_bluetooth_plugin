import 'dart:typed_data';

import '../flutter_bluetooth_plugin_models.dart';

/// Shared validation for the public facade and the MethodChannel boundary.
///
/// Platform-specific UUID aliases such as Web Bluetooth service names are
/// intentionally accepted. Only values that are invalid on every platform are
/// rejected here.
abstract final class BluetoothArgumentValidator {
  static const int maxGattAttributeValueLength = 512;

  /// Ensures that a required identifier contains a non-whitespace character.
  static void nonEmpty(String value, String parameterName) {
    if (value.trim().isEmpty) {
      throw ArgumentError.value(
        value,
        parameterName,
        'must not be empty or contain only whitespace',
      );
    }
  }

  /// Validates an optional identifier when it is present.
  static void optionalNonEmpty(String? value, String parameterName) {
    if (value != null) {
      nonEmpty(value, parameterName);
    }
  }

  /// Validates every identifier in a collection.
  static void nonEmptyItems(Iterable<String> values, String parameterName) {
    var index = 0;
    for (final value in values) {
      if (value.trim().isEmpty) {
        throw ArgumentError.value(
          value,
          '$parameterName[$index]',
          'must not be empty or contain only whitespace',
        );
      }
      index += 1;
    }
  }

  /// Ensures that an optional timeout is strictly positive.
  static void positiveTimeout(Duration? timeout, String parameterName) {
    if (timeout != null && timeout <= Duration.zero) {
      throw ArgumentError.value(
        timeout,
        parameterName,
        'must be greater than Duration.zero',
      );
    }
  }

  /// Validates the ATT MTU range defined by the Bluetooth specification.
  static void mtu(int mtu) {
    if (mtu < 23 || mtu > 517) {
      throw RangeError.range(mtu, 23, 517, 'mtu');
    }
  }

  /// Rejects the sentinel PHY value when configuring a preferred PHY.
  static void preferredPhy(BluetoothPhy phy, String parameterName) {
    if (phy == BluetoothPhy.unknown) {
      throw ArgumentError.value(
        phy,
        parameterName,
        'BluetoothPhy.unknown cannot be requested',
      );
    }
  }

  /// Validates Android PHY option constants (no preference, S=2, or S=8).
  static void phyOptions(int phyOptions) {
    if (phyOptions < 0 || phyOptions > 2) {
      throw RangeError.range(phyOptions, 0, 2, 'phyOptions');
    }
  }

  /// Validates identifiers and company IDs in advertisement data.
  static void advertisementData(
    BluetoothAdvertisementData data,
    String parameterName,
  ) {
    nonEmptyItems(data.serviceUuids, '$parameterName.serviceUuids');
    for (final companyId in data.manufacturerData.keys) {
      if (companyId < 0 || companyId > 0xffff) {
        throw RangeError.range(
          companyId,
          0,
          0xffff,
          '$parameterName.manufacturerData company ID',
        );
      }
    }
    nonEmptyItems(data.serviceData.keys, '$parameterName.serviceData');
  }

  /// Validates advertising settings that cannot be represented natively.
  static void advertisingSettings(BluetoothAdvertisingSettings settings) {
    positiveTimeout(settings.timeout, 'settings.timeout');
  }

  /// Validates the nested identifiers used to register a local GATT server.
  static void gattServices(List<BluetoothGattService> services) {
    final serviceUuids = <String>{};
    final includedGraph = <String, List<String>>{};
    for (var serviceIndex = 0;
        serviceIndex < services.length;
        serviceIndex += 1) {
      final service = services[serviceIndex];
      final servicePath = 'services[$serviceIndex]';
      bluetoothUuid(service.uuid, '$servicePath.uuid');
      final canonicalServiceUuid = canonicalBluetoothUuid(service.uuid);
      if (!serviceUuids.add(canonicalServiceUuid)) {
        throw ArgumentError.value(
          service.uuid,
          '$servicePath.uuid',
          'must be unique across the GATT server',
        );
      }
      nonEmptyItems(
        service.includedServices,
        '$servicePath.includedServices',
      );
      for (var includedIndex = 0;
          includedIndex < service.includedServices.length;
          includedIndex += 1) {
        bluetoothUuid(
          service.includedServices[includedIndex],
          '$servicePath.includedServices[$includedIndex]',
        );
      }
      final characteristicUuids = <String>{};
      for (var characteristicIndex = 0;
          characteristicIndex < service.characteristics.length;
          characteristicIndex += 1) {
        final characteristic = service.characteristics[characteristicIndex];
        final characteristicPath =
            '$servicePath.characteristics[$characteristicIndex]';
        bluetoothUuid(characteristic.uuid, '$characteristicPath.uuid');
        final canonicalCharacteristicUuid =
            canonicalBluetoothUuid(characteristic.uuid);
        if (!characteristicUuids.add(canonicalCharacteristicUuid)) {
          throw ArgumentError.value(
            characteristic.uuid,
            '$characteristicPath.uuid',
            'must be unique within service ${service.uuid}',
          );
        }
        bluetoothUuid(
          characteristic.serviceUuid,
          '$characteristicPath.serviceUuid',
        );
        if (canonicalBluetoothUuid(characteristic.serviceUuid) !=
            canonicalServiceUuid) {
          throw ArgumentError.value(
            characteristic.serviceUuid,
            '$characteristicPath.serviceUuid',
            'must match parent service UUID ${service.uuid}',
          );
        }
        gattAttributeValue(characteristic.value, '$characteristicPath.value');
        final descriptorUuids = <String>{};
        for (var descriptorIndex = 0;
            descriptorIndex < characteristic.descriptors.length;
            descriptorIndex += 1) {
          final descriptor = characteristic.descriptors[descriptorIndex];
          final descriptorPath =
              '$characteristicPath.descriptors[$descriptorIndex]';
          bluetoothUuid(descriptor.uuid, '$descriptorPath.uuid');
          final canonicalDescriptorUuid =
              canonicalBluetoothUuid(descriptor.uuid);
          if (!descriptorUuids.add(canonicalDescriptorUuid)) {
            throw ArgumentError.value(
              descriptor.uuid,
              '$descriptorPath.uuid',
              'must be unique within characteristic ${characteristic.uuid}',
            );
          }
          optionalNonEmpty(
            descriptor.characteristicUuid,
            '$descriptorPath.characteristicUuid',
          );
          final descriptorCharacteristicUuid = descriptor.characteristicUuid;
          if (descriptorCharacteristicUuid != null) {
            bluetoothUuid(
              descriptorCharacteristicUuid,
              '$descriptorPath.characteristicUuid',
            );
            if (canonicalBluetoothUuid(descriptorCharacteristicUuid) !=
                canonicalCharacteristicUuid) {
              throw ArgumentError.value(
                descriptorCharacteristicUuid,
                '$descriptorPath.characteristicUuid',
                'must match parent characteristic UUID '
                    '${characteristic.uuid}',
              );
            }
          }
          gattAttributeValue(descriptor.value, '$descriptorPath.value');
        }
      }
    }

    for (var serviceIndex = 0;
        serviceIndex < services.length;
        serviceIndex += 1) {
      final service = services[serviceIndex];
      final servicePath = 'services[$serviceIndex]';
      final serviceUuid = canonicalBluetoothUuid(service.uuid);
      final includedUuids = <String>{};
      for (var includedIndex = 0;
          includedIndex < service.includedServices.length;
          includedIndex += 1) {
        final includedUuid = canonicalBluetoothUuid(
          service.includedServices[includedIndex],
          '$servicePath.includedServices[$includedIndex]',
        );
        if (includedUuid == serviceUuid) {
          throw ArgumentError.value(
            service.includedServices[includedIndex],
            '$servicePath.includedServices[$includedIndex]',
            'must not reference its parent service',
          );
        }
        if (!serviceUuids.contains(includedUuid)) {
          throw ArgumentError.value(
            service.includedServices[includedIndex],
            '$servicePath.includedServices[$includedIndex]',
            'must reference another service in this GATT server',
          );
        }
        if (!includedUuids.add(includedUuid)) {
          throw ArgumentError.value(
            service.includedServices[includedIndex],
            '$servicePath.includedServices[$includedIndex]',
            'must not be repeated within this service',
          );
        }
      }
      includedGraph[serviceUuid] = includedUuids.toList(growable: false);
    }
    _validateIncludedServiceCycles(includedGraph);
  }

  static void _validateIncludedServiceCycles(
    Map<String, List<String>> graph,
  ) {
    final visiting = <String>{};
    final visited = <String>{};

    void visit(String uuid) {
      if (visited.contains(uuid)) {
        return;
      }
      if (!visiting.add(uuid)) {
        throw ArgumentError.value(
          uuid,
          'includedServices',
          'must not contain a dependency cycle',
        );
      }
      for (final includedUuid in graph[uuid] ?? const <String>[]) {
        visit(includedUuid);
      }
      visiting.remove(uuid);
      visited.add(uuid);
    }

    for (final uuid in graph.keys) {
      visit(uuid);
    }
  }

  /// Validates the 4-, 8-, or 128-bit UUID forms accepted by all native
  /// Bluetooth implementations.
  static void bluetoothUuid(String value, String parameterName) {
    nonEmpty(value, parameterName);
    canonicalBluetoothUuid(value, parameterName);
  }

  /// Returns the canonical lowercase 128-bit representation used for
  /// duplicate and parent/child comparisons.
  static String canonicalBluetoothUuid(
    String value, [
    String parameterName = 'uuid',
  ]) {
    nonEmpty(value, parameterName);
    final normalized = value.trim();
    final compact = normalized.replaceAll('-', '');
    final isHex = RegExp(r'^[0-9a-fA-F]+$').hasMatch(compact);
    final isValid = isHex &&
        ((compact.length == 4 && normalized == compact) ||
            (compact.length == 8 && normalized == compact) ||
            (compact.length == 32 &&
                (normalized == compact ||
                    RegExp(
                      r'^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$',
                    ).hasMatch(normalized))));
    if (!isValid) {
      throw ArgumentError.value(
        value,
        parameterName,
        'must be a 4-, 8-, or 128-bit hexadecimal Bluetooth UUID',
      );
    }
    if (compact.length == 4 || compact.length == 8) {
      return '${compact.padLeft(8, '0').toLowerCase()}'
          '-0000-1000-8000-00805f9b34fb';
    }
    if (compact.length == 32) {
      final lower = compact.toLowerCase();
      return '${lower.substring(0, 8)}-${lower.substring(8, 12)}-'
          '${lower.substring(12, 16)}-${lower.substring(16, 20)}-'
          '${lower.substring(20)}';
    }
    return normalized.toLowerCase();
  }

  /// Validates the maximum ATT attribute value accepted by GATT servers.
  static void gattAttributeValue(Uint8List value, String parameterName) {
    if (value.length > maxGattAttributeValueLength) {
      throw RangeError.range(
        value.length,
        0,
        maxGattAttributeValueLength,
        '$parameterName.length',
      );
    }
  }
}
