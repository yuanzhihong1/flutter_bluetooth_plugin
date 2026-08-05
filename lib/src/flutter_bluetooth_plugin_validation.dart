import '../flutter_bluetooth_plugin_models.dart';

/// Shared validation for the public facade and the MethodChannel boundary.
///
/// Platform-specific UUID aliases such as Web Bluetooth service names are
/// intentionally accepted. Only values that are invalid on every platform are
/// rejected here.
abstract final class BluetoothArgumentValidator {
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
    for (var serviceIndex = 0;
        serviceIndex < services.length;
        serviceIndex += 1) {
      final service = services[serviceIndex];
      final servicePath = 'services[$serviceIndex]';
      nonEmpty(service.uuid, '$servicePath.uuid');
      if (!serviceUuids.add(service.uuid.toLowerCase())) {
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
      final characteristicUuids = <String>{};
      for (var characteristicIndex = 0;
          characteristicIndex < service.characteristics.length;
          characteristicIndex += 1) {
        final characteristic = service.characteristics[characteristicIndex];
        final characteristicPath =
            '$servicePath.characteristics[$characteristicIndex]';
        nonEmpty(characteristic.uuid, '$characteristicPath.uuid');
        if (!characteristicUuids.add(characteristic.uuid.toLowerCase())) {
          throw ArgumentError.value(
            characteristic.uuid,
            '$characteristicPath.uuid',
            'must be unique within service ${service.uuid}',
          );
        }
        nonEmpty(
          characteristic.serviceUuid,
          '$characteristicPath.serviceUuid',
        );
        if (characteristic.serviceUuid.toLowerCase() !=
            service.uuid.toLowerCase()) {
          throw ArgumentError.value(
            characteristic.serviceUuid,
            '$characteristicPath.serviceUuid',
            'must match parent service UUID ${service.uuid}',
          );
        }
        final descriptorUuids = <String>{};
        for (var descriptorIndex = 0;
            descriptorIndex < characteristic.descriptors.length;
            descriptorIndex += 1) {
          final descriptor = characteristic.descriptors[descriptorIndex];
          final descriptorPath =
              '$characteristicPath.descriptors[$descriptorIndex]';
          nonEmpty(descriptor.uuid, '$descriptorPath.uuid');
          if (!descriptorUuids.add(descriptor.uuid.toLowerCase())) {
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
          if (descriptorCharacteristicUuid != null &&
              descriptorCharacteristicUuid.toLowerCase() !=
                  characteristic.uuid.toLowerCase()) {
            throw ArgumentError.value(
              descriptorCharacteristicUuid,
              '$descriptorPath.characteristicUuid',
              'must match parent characteristic UUID '
                  '${characteristic.uuid}',
            );
          }
        }
      }
    }
  }
}
