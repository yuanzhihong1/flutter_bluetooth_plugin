import 'dart:async';
import 'dart:typed_data';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

import 'flutter_bluetooth_plugin_models.dart';
import 'flutter_bluetooth_plugin_platform_interface.dart';
import 'src/flutter_bluetooth_plugin_validation.dart';

/// 基于 Flutter MethodChannel 的默认平台实现。
///
/// 该类主要供插件注册和测试使用；业务侧通常直接使用 `FlutterBluetoothPlugin`。
class MethodChannelFlutterBluetoothPlugin
    extends FlutterBluetoothPluginPlatform {
  /// 与原生平台通信的 MethodChannel。
  ///
  /// 默认通道名为 `flutter_bluetooth_plugin`，仅测试或自定义平台实现通常需要直接访问。
  @visibleForTesting
  final methodChannel = const MethodChannel('flutter_bluetooth_plugin');

  /// 接收扫描、状态、通知、RSSI、MTU 等事件的 EventChannel。
  ///
  /// 默认通道名为 `flutter_bluetooth_plugin/events`。
  @visibleForTesting
  final eventChannel = const EventChannel('flutter_bluetooth_plugin/events');

  Stream<Map<String, dynamic>>? _events;

  Stream<Map<String, dynamic>> get _eventStream {
    _events ??= eventChannel.receiveBroadcastStream().map((Object? event) {
      final payload = _asStringMap(
        event,
        context: 'event channel payload',
      );
      _requiredStringFromPlatform(
        payload['type'],
        context: 'event channel payload.type',
      );
      return payload;
    });
    return _events!;
  }

  /// 实现 [FlutterBluetoothPluginPlatform.getPlatformVersion]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<String?> getPlatformVersion() async {
    final version = await methodChannel.invokeMethod<Object?>(
      'getPlatformVersion',
    );
    return _nullableStringFromPlatform(
      version,
      context: 'getPlatformVersion response',
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.isSupported]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<bool> isSupported() async {
    return _boolFromPlatform(
      await methodChannel.invokeMethod<Object?>('isSupported'),
      context: 'isSupported response',
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.getAdapterState]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<BluetoothAdapterState> getAdapterState() async {
    final state = await methodChannel.invokeMethod<Object?>('getAdapterState');
    return bluetoothAdapterStateFromString(
      _requiredStringFromPlatform(
        state,
        context: 'getAdapterState response',
      ),
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.getAdapterInfo]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<BluetoothAdapterInfo> getAdapterInfo() async {
    final response = await methodChannel.invokeMethod<Object?>(
      'getAdapterInfo',
    );
    return BluetoothAdapterInfo.fromMap(
      _asStringMap(response, context: 'getAdapterInfo response'),
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.isScanning]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<bool> isScanning() async {
    return _boolFromPlatform(
      await methodChannel.invokeMethod<Object?>('isScanning'),
      context: 'isScanning response',
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.setAdapterName]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<bool> setAdapterName(String name) async {
    BluetoothArgumentValidator.nonEmpty(name, 'name');
    return _boolFromPlatform(
      await methodChannel.invokeMethod<Object?>(
        'setAdapterName',
        <String, dynamic>{'name': name},
      ),
      context: 'setAdapterName response',
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.adapterStateChanges]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Stream<BluetoothAdapterState> get adapterStateChanges {
    return _eventStream.where((event) => event['type'] == 'adapterState').map(
          (event) => bluetoothAdapterStateFromString(
            _nullableStringFromPlatform(
              event['state'],
              context: 'adapterState event.state',
            ),
          ),
        );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.checkPermissions]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<Map<String, BluetoothPermissionStatus>> checkPermissions() async {
    final response = await methodChannel.invokeMethod<Object?>(
      'checkPermissions',
    );
    return _permissionMapFromPlatform(response);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.requestPermissions]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<Map<String, BluetoothPermissionStatus>> requestPermissions() async {
    final response = await methodChannel.invokeMethod<Object?>(
      'requestPermissions',
    );
    return _permissionMapFromPlatform(response);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.requestEnable]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<bool> requestEnable() async {
    return _boolFromPlatform(
      await methodChannel.invokeMethod<Object?>('requestEnable'),
      context: 'requestEnable response',
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.openBluetoothSettings]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> openBluetoothSettings() async {
    await methodChannel.invokeMethod<void>('openBluetoothSettings');
  }

  /// 实现 [FlutterBluetoothPluginPlatform.startScan]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> startScan({
    List<String> serviceUuids = const <String>[],
    Duration? timeout,
    bool allowDuplicates = false,
    BluetoothScanMode scanMode = BluetoothScanMode.ble,
  }) async {
    BluetoothArgumentValidator.nonEmptyItems(serviceUuids, 'serviceUuids');
    BluetoothArgumentValidator.positiveTimeout(timeout, 'timeout');
    await methodChannel.invokeMethod<void>('startScan', <String, dynamic>{
      'serviceUuids': serviceUuids,
      'timeoutMs': timeout?.inMilliseconds,
      'allowDuplicates': allowDuplicates,
      'scanMode': scanMode.name,
    });
  }

  /// 实现 [FlutterBluetoothPluginPlatform.stopScan]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> stopScan() async {
    await methodChannel.invokeMethod<void>('stopScan');
  }

  /// 实现 [FlutterBluetoothPluginPlatform.scanResults]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Stream<BluetoothScanResult> get scanResults {
    return _eventStream
        .where((event) => event['type'] == 'scanResult')
        .map(BluetoothScanResult.fromMap);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.scanEvents]。
  @override
  Stream<BluetoothScanEvent> get scanEvents {
    return _eventStream
        .where((event) =>
            event['type'] == 'scanState' ||
            event['type'] == 'scanResult' ||
            event['type'] == 'scanError')
        .map(BluetoothScanEvent.fromMap);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.scanStateChanges]。
  @override
  Stream<BluetoothScanStateEvent> get scanStateChanges {
    return _eventStream
        .where((event) => event['type'] == 'scanState')
        .map(BluetoothScanStateEvent.fromMap);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.scanErrors]。
  @override
  Stream<BluetoothScanError> get scanErrors {
    return _eventStream
        .where((event) => event['type'] == 'scanError')
        .map(BluetoothScanError.fromMap);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.getBondedDevices]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<List<BluetoothDevice>> getBondedDevices() async {
    final response = await methodChannel.invokeMethod<Object?>(
      'getBondedDevices',
    );
    return _deviceListFromPlatform(response);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.getConnectedDevices]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<List<BluetoothDevice>> getConnectedDevices({
    List<String> serviceUuids = const <String>[],
  }) async {
    BluetoothArgumentValidator.nonEmptyItems(serviceUuids, 'serviceUuids');
    final response = await methodChannel.invokeMethod<Object?>(
      'getConnectedDevices',
      <String, dynamic>{'serviceUuids': serviceUuids},
    );
    return _deviceListFromPlatform(response);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.getDevice]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<BluetoothDevice?> getDevice(String deviceId) async {
    BluetoothArgumentValidator.nonEmpty(deviceId, 'deviceId');
    final response = await methodChannel.invokeMethod<Object?>(
      'getDevice',
      <String, dynamic>{'deviceId': deviceId},
    );
    if (response == null) {
      return null;
    }
    final device = _asStringMap(response, context: 'getDevice response');
    if (device.isEmpty) {
      return null;
    }
    return BluetoothDevice.fromMap(device);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.getDevices]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<List<BluetoothDevice>> getDevices(List<String> deviceIds) async {
    BluetoothArgumentValidator.nonEmptyItems(deviceIds, 'deviceIds');
    final response = await methodChannel.invokeMethod<Object?>(
      'getDevices',
      <String, dynamic>{'deviceIds': deviceIds},
    );
    return _deviceListFromPlatform(response);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.connect]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> connect(
    String deviceId, {
    bool autoConnect = false,
    Duration? timeout,
  }) async {
    BluetoothArgumentValidator.nonEmpty(deviceId, 'deviceId');
    BluetoothArgumentValidator.positiveTimeout(timeout, 'timeout');
    await methodChannel.invokeMethod<void>('connect', <String, dynamic>{
      'deviceId': deviceId,
      'autoConnect': autoConnect,
      'timeoutMs': timeout?.inMilliseconds,
    });
  }

  /// 实现 [FlutterBluetoothPluginPlatform.disconnect]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> disconnect(String deviceId) async {
    BluetoothArgumentValidator.nonEmpty(deviceId, 'deviceId');
    await methodChannel.invokeMethod<void>('disconnect', <String, dynamic>{
      'deviceId': deviceId,
    });
  }

  /// 实现 [FlutterBluetoothPluginPlatform.getConnectionState]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<BluetoothConnectionState> getConnectionState(String deviceId) async {
    BluetoothArgumentValidator.nonEmpty(deviceId, 'deviceId');
    final state = await methodChannel.invokeMethod<Object?>(
      'getConnectionState',
      <String, dynamic>{'deviceId': deviceId},
    );
    return bluetoothConnectionStateFromString(
      _requiredStringFromPlatform(
        state,
        context: 'getConnectionState response',
      ),
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.connectionStateChanges]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Stream<BluetoothConnectionStateEvent> get connectionStateChanges {
    return _eventStream
        .where((event) => event['type'] == 'connectionState')
        .map(BluetoothConnectionStateEvent.fromMap);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.discoverServices]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<List<BluetoothGattService>> discoverServices(String deviceId) async {
    BluetoothArgumentValidator.nonEmpty(deviceId, 'deviceId');
    final response = await methodChannel.invokeMethod<Object?>(
      'discoverServices',
      <String, dynamic>{'deviceId': deviceId},
    );
    return _listFromPlatform(response, context: 'discoverServices response')
        .map((item) => BluetoothGattService.fromMap(_asStringMap(item)))
        .toList(growable: false);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.readCharacteristic]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<Uint8List> readCharacteristic({
    required String deviceId,
    required String serviceUuid,
    required String characteristicUuid,
  }) async {
    _validateGattCharacteristicPath(
      deviceId: deviceId,
      serviceUuid: serviceUuid,
      characteristicUuid: characteristicUuid,
    );
    final response = await methodChannel.invokeMethod<Object?>(
      'readCharacteristic',
      <String, dynamic>{
        'deviceId': deviceId,
        'serviceUuid': serviceUuid,
        'characteristicUuid': characteristicUuid,
      },
    );
    return _byteListFromPlatform(response);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.writeCharacteristic]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> writeCharacteristic({
    required String deviceId,
    required String serviceUuid,
    required String characteristicUuid,
    required Uint8List value,
    BluetoothWriteType writeType = BluetoothWriteType.withResponse,
  }) async {
    _validateGattCharacteristicPath(
      deviceId: deviceId,
      serviceUuid: serviceUuid,
      characteristicUuid: characteristicUuid,
    );
    BluetoothArgumentValidator.gattAttributeValue(value, 'value');
    await methodChannel
        .invokeMethod<void>('writeCharacteristic', <String, dynamic>{
      'deviceId': deviceId,
      'serviceUuid': serviceUuid,
      'characteristicUuid': characteristicUuid,
      'value': Uint8List.fromList(value),
      'writeType': writeType.name,
    });
  }

  /// 实现 [FlutterBluetoothPluginPlatform.setCharacteristicNotificationsEnabled]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> setCharacteristicNotificationsEnabled({
    required String deviceId,
    required String serviceUuid,
    required String characteristicUuid,
    required bool enabled,
  }) async {
    _validateGattCharacteristicPath(
      deviceId: deviceId,
      serviceUuid: serviceUuid,
      characteristicUuid: characteristicUuid,
    );
    await methodChannel
        .invokeMethod<void>('setCharacteristicNotification', <String, dynamic>{
      'deviceId': deviceId,
      'serviceUuid': serviceUuid,
      'characteristicUuid': characteristicUuid,
      'enable': enabled,
    });
  }

  /// 实现 [FlutterBluetoothPluginPlatform.characteristicValueEvents]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Stream<BluetoothCharacteristicValueEvent> get characteristicValueEvents {
    return _eventStream
        .where((event) => event['type'] == 'characteristicValue')
        .map(BluetoothCharacteristicValueEvent.fromMap);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.readDescriptor]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<Uint8List> readDescriptor({
    required String deviceId,
    required String serviceUuid,
    required String characteristicUuid,
    required String descriptorUuid,
  }) async {
    _validateGattDescriptorPath(
      deviceId: deviceId,
      serviceUuid: serviceUuid,
      characteristicUuid: characteristicUuid,
      descriptorUuid: descriptorUuid,
    );
    final response = await methodChannel.invokeMethod<Object?>(
      'readDescriptor',
      <String, dynamic>{
        'deviceId': deviceId,
        'serviceUuid': serviceUuid,
        'characteristicUuid': characteristicUuid,
        'descriptorUuid': descriptorUuid,
      },
    );
    return _byteListFromPlatform(response);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.writeDescriptor]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> writeDescriptor({
    required String deviceId,
    required String serviceUuid,
    required String characteristicUuid,
    required String descriptorUuid,
    required Uint8List value,
  }) async {
    _validateGattDescriptorPath(
      deviceId: deviceId,
      serviceUuid: serviceUuid,
      characteristicUuid: characteristicUuid,
      descriptorUuid: descriptorUuid,
    );
    BluetoothArgumentValidator.gattAttributeValue(value, 'value');
    await methodChannel.invokeMethod<void>('writeDescriptor', <String, dynamic>{
      'deviceId': deviceId,
      'serviceUuid': serviceUuid,
      'characteristicUuid': characteristicUuid,
      'descriptorUuid': descriptorUuid,
      'value': Uint8List.fromList(value),
    });
  }

  /// 实现 [FlutterBluetoothPluginPlatform.descriptorValueEvents]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Stream<BluetoothDescriptorValueEvent> get descriptorValueEvents {
    return _eventStream
        .where((event) => event['type'] == 'descriptorValue')
        .map(BluetoothDescriptorValueEvent.fromMap);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.readRssi]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<int> readRssi(String deviceId) async {
    BluetoothArgumentValidator.nonEmpty(deviceId, 'deviceId');
    return _intFromPlatform(
      await methodChannel.invokeMethod<Object?>('readRssi', <String, dynamic>{
        'deviceId': deviceId,
      }),
      context: 'readRssi response',
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.rssiUpdates]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Stream<BluetoothRssiEvent> get rssiUpdates {
    return _eventStream
        .where((event) => event['type'] == 'rssi')
        .map(BluetoothRssiEvent.fromMap);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.requestMtu]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<int> requestMtu(String deviceId, int mtu) async {
    BluetoothArgumentValidator.nonEmpty(deviceId, 'deviceId');
    BluetoothArgumentValidator.mtu(mtu);
    return _intFromPlatform(
      await methodChannel.invokeMethod<Object?>(
        'requestMtu',
        <String, dynamic>{'deviceId': deviceId, 'mtu': mtu},
      ),
      context: 'requestMtu response',
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.getMaximumWriteLength]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<int> getMaximumWriteLength(
    String deviceId, {
    bool withoutResponse = true,
  }) async {
    BluetoothArgumentValidator.nonEmpty(deviceId, 'deviceId');
    return _intFromPlatform(
      await methodChannel.invokeMethod<Object?>(
        'getMaximumWriteLength',
        <String, dynamic>{
          'deviceId': deviceId,
          'withoutResponse': withoutResponse,
        },
      ),
      context: 'getMaximumWriteLength response',
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.mtuUpdates]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Stream<BluetoothMtuEvent> get mtuUpdates {
    return _eventStream
        .where((event) => event['type'] == 'mtu')
        .map(BluetoothMtuEvent.fromMap);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.setPreferredPhy]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> setPreferredPhy({
    required String deviceId,
    required BluetoothPhy txPhy,
    required BluetoothPhy rxPhy,
    int phyOptions = 0,
  }) async {
    BluetoothArgumentValidator.nonEmpty(deviceId, 'deviceId');
    BluetoothArgumentValidator.preferredPhy(txPhy, 'txPhy');
    BluetoothArgumentValidator.preferredPhy(rxPhy, 'rxPhy');
    BluetoothArgumentValidator.phyOptions(phyOptions);
    await methodChannel.invokeMethod<void>('setPreferredPhy', <String, dynamic>{
      'deviceId': deviceId,
      'txPhy': txPhy.name,
      'rxPhy': rxPhy.name,
      'phyOptions': phyOptions,
    });
  }

  /// 实现 [FlutterBluetoothPluginPlatform.readPhy]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<BluetoothPhyEvent> readPhy(String deviceId) async {
    BluetoothArgumentValidator.nonEmpty(deviceId, 'deviceId');
    final response = await methodChannel.invokeMethod<Object?>(
      'readPhy',
      <String, dynamic>{'deviceId': deviceId},
    );
    return BluetoothPhyEvent.fromMap(
      _asStringMap(response, context: 'readPhy response'),
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.phyUpdates]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Stream<BluetoothPhyEvent> get phyUpdates {
    return _eventStream
        .where((event) => event['type'] == 'phy')
        .map(BluetoothPhyEvent.fromMap);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.requestConnectionPriority]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<bool> requestConnectionPriority(
    String deviceId,
    BluetoothConnectionPriority priority,
  ) async {
    BluetoothArgumentValidator.nonEmpty(deviceId, 'deviceId');
    return _boolFromPlatform(
      await methodChannel.invokeMethod<Object?>(
        'requestConnectionPriority',
        <String, dynamic>{'deviceId': deviceId, 'priority': priority.name},
      ),
      context: 'requestConnectionPriority response',
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.createBond]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<bool> createBond(String deviceId) async {
    BluetoothArgumentValidator.nonEmpty(deviceId, 'deviceId');
    return _boolFromPlatform(
      await methodChannel.invokeMethod<Object?>(
        'createBond',
        <String, dynamic>{'deviceId': deviceId},
      ),
      context: 'createBond response',
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.removeBond]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<bool> removeBond(String deviceId) async {
    BluetoothArgumentValidator.nonEmpty(deviceId, 'deviceId');
    return _boolFromPlatform(
      await methodChannel.invokeMethod<Object?>(
        'removeBond',
        <String, dynamic>{'deviceId': deviceId},
      ),
      context: 'removeBond response',
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.bondStateChanges]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Stream<BluetoothBondStateEvent> get bondStateChanges {
    return _eventStream
        .where((event) => event['type'] == 'bondState')
        .map(BluetoothBondStateEvent.fromMap);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.isPeripheralModeSupported]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<bool> isPeripheralModeSupported() async {
    return _boolFromPlatform(
      await methodChannel.invokeMethod<Object?>('isPeripheralSupported'),
      context: 'isPeripheralSupported response',
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.startAdvertising]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> startAdvertising({
    BluetoothAdvertisementData advertisementData =
        const BluetoothAdvertisementData(),
    BluetoothAdvertisementData? scanResponse,
    BluetoothAdvertisingSettings settings =
        const BluetoothAdvertisingSettings(),
  }) async {
    BluetoothArgumentValidator.advertisementData(
      advertisementData,
      'advertisementData',
    );
    if (scanResponse != null) {
      BluetoothArgumentValidator.advertisementData(
        scanResponse,
        'scanResponse',
      );
    }
    BluetoothArgumentValidator.advertisingSettings(settings);
    await methodChannel
        .invokeMethod<void>('startAdvertising', <String, dynamic>{
      'advertisementData': advertisementData.toMap(),
      'scanResponse': scanResponse?.toMap(),
      'settings': settings.toMap(),
    });
  }

  /// 实现 [FlutterBluetoothPluginPlatform.stopAdvertising]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> stopAdvertising() async {
    await methodChannel.invokeMethod<void>('stopAdvertising');
  }

  /// 实现 [FlutterBluetoothPluginPlatform.advertisingStateChanges]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Stream<BluetoothAdvertisingStateEvent> get advertisingStateChanges {
    return _eventStream
        .where((event) => event['type'] == 'advertisingState')
        .map(BluetoothAdvertisingStateEvent.fromMap);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.setGattServerServices]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> setGattServerServices(
    List<BluetoothGattService> services,
  ) async {
    BluetoothArgumentValidator.gattServices(services);
    await methodChannel.invokeMethod<void>(
      'setGattServerServices',
      <String, dynamic>{
        'services': services.map((service) => service.toMap()).toList(),
      },
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.clearGattServerServices]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> clearGattServerServices() async {
    await methodChannel.invokeMethod<void>('clearGattServerServices');
  }

  /// 实现 [FlutterBluetoothPluginPlatform.updateLocalCharacteristicValue]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> updateLocalCharacteristicValue({
    required String serviceUuid,
    required String characteristicUuid,
    required Uint8List value,
  }) async {
    BluetoothArgumentValidator.nonEmpty(serviceUuid, 'serviceUuid');
    BluetoothArgumentValidator.nonEmpty(
      characteristicUuid,
      'characteristicUuid',
    );
    BluetoothArgumentValidator.gattAttributeValue(value, 'value');
    await methodChannel
        .invokeMethod<void>('updateLocalCharacteristicValue', <String, dynamic>{
      'serviceUuid': serviceUuid,
      'characteristicUuid': characteristicUuid,
      'value': Uint8List.fromList(value),
    });
  }

  /// 实现 [FlutterBluetoothPluginPlatform.notifyGattServerCharacteristic]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<bool> notifyGattServerCharacteristic({
    String? deviceId,
    required String serviceUuid,
    required String characteristicUuid,
    required Uint8List value,
    bool confirm = false,
  }) async {
    BluetoothArgumentValidator.optionalNonEmpty(deviceId, 'deviceId');
    BluetoothArgumentValidator.nonEmpty(serviceUuid, 'serviceUuid');
    BluetoothArgumentValidator.nonEmpty(
      characteristicUuid,
      'characteristicUuid',
    );
    BluetoothArgumentValidator.gattAttributeValue(value, 'value');
    return _boolFromPlatform(
      await methodChannel.invokeMethod<Object?>(
        'notifyGattServerCharacteristic',
        <String, dynamic>{
          'deviceId': deviceId,
          'serviceUuid': serviceUuid,
          'characteristicUuid': characteristicUuid,
          'value': Uint8List.fromList(value),
          'confirm': confirm,
        },
      ),
      context: 'notifyGattServerCharacteristic response',
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.gattServerEvents]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Stream<BluetoothGattServerEvent> get gattServerEvents {
    return _eventStream
        .where((event) => event['type'] == 'gattServerRequest')
        .map(BluetoothGattServerEvent.fromMap);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.connectClassic]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> connectClassic({
    required String deviceId,
    required String serviceUuid,
    bool secure = true,
    Duration? timeout,
  }) async {
    BluetoothArgumentValidator.nonEmpty(deviceId, 'deviceId');
    BluetoothArgumentValidator.nonEmpty(serviceUuid, 'serviceUuid');
    BluetoothArgumentValidator.positiveTimeout(timeout, 'timeout');
    await methodChannel.invokeMethod<void>('connectClassic', <String, dynamic>{
      'deviceId': deviceId,
      'serviceUuid': serviceUuid,
      'secure': secure,
      'timeoutMs': timeout?.inMilliseconds,
    });
  }

  /// 实现 [FlutterBluetoothPluginPlatform.startClassicServer]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> startClassicServer({
    required String serviceUuid,
    String serviceName = 'FlutterBluetoothPlugin',
    bool secure = true,
  }) async {
    BluetoothArgumentValidator.nonEmpty(serviceUuid, 'serviceUuid');
    BluetoothArgumentValidator.nonEmpty(serviceName, 'serviceName');
    await methodChannel.invokeMethod<void>(
      'startClassicServer',
      <String, dynamic>{
        'serviceUuid': serviceUuid,
        'serviceName': serviceName,
        'secure': secure,
      },
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.stopClassicServer]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> stopClassicServer() async {
    await methodChannel.invokeMethod<void>('stopClassicServer');
  }

  /// 实现 [FlutterBluetoothPluginPlatform.disconnectClassic]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> disconnectClassic(String deviceId) async {
    BluetoothArgumentValidator.nonEmpty(deviceId, 'deviceId');
    await methodChannel.invokeMethod<void>(
      'disconnectClassic',
      <String, dynamic>{'deviceId': deviceId},
    );
  }

  /// 实现 [FlutterBluetoothPluginPlatform.writeClassic]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Future<void> writeClassic(String deviceId, Uint8List value) async {
    BluetoothArgumentValidator.nonEmpty(deviceId, 'deviceId');
    await methodChannel.invokeMethod<void>('writeClassic', <String, dynamic>{
      'deviceId': deviceId,
      'value': Uint8List.fromList(value),
    });
  }

  /// 实现 [FlutterBluetoothPluginPlatform.classicConnectionStateChanges]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Stream<BluetoothClassicConnectionEvent> get classicConnectionStateChanges {
    return _eventStream
        .where((event) => event['type'] == 'classicConnection')
        .map(BluetoothClassicConnectionEvent.fromMap);
  }

  /// 实现 [FlutterBluetoothPluginPlatform.classicDataEvents]。
  ///
  /// 参数、默认值、平台差异和推荐值见平台接口文档。
  @override
  Stream<BluetoothClassicDataEvent> get classicDataEvents {
    return _eventStream
        .where((event) => event['type'] == 'classicData')
        .map(BluetoothClassicDataEvent.fromMap);
  }

  Map<String, BluetoothPermissionStatus> _permissionMapFromPlatform(
    Object? response,
  ) {
    final permissions = _asStringMap(response, context: 'permissions response');
    return permissions.map(
      (key, value) => MapEntry(
        key,
        bluetoothPermissionStatusFromString(
          _requiredStringFromPlatform(
            value,
            context: 'permissions response.$key',
          ),
        ),
      ),
    );
  }

  List<BluetoothDevice> _deviceListFromPlatform(Object? response) {
    return _listFromPlatform(response, context: 'device list response')
        .map((item) => BluetoothDevice.fromMap(_asStringMap(item)))
        .toList(growable: false);
  }

  List<dynamic> _listFromPlatform(
    Object? value, {
    required String context,
  }) {
    if (value is! List) {
      throw FormatException(
        'Expected $context to be a list, received ${value.runtimeType}.',
        value,
      );
    }
    return List<dynamic>.from(value);
  }

  String? _nullableStringFromPlatform(
    Object? value, {
    required String context,
  }) {
    if (value == null) {
      return null;
    }
    if (value is String) {
      return value;
    }
    throw FormatException(
      'Expected $context to be a string, received ${value.runtimeType}.',
      value,
    );
  }

  String _requiredStringFromPlatform(
    Object? value, {
    required String context,
  }) {
    final result = _nullableStringFromPlatform(value, context: context);
    if (result == null || result.trim().isEmpty) {
      throw FormatException(
          'Expected $context to be a non-empty string.', value);
    }
    return result;
  }

  bool _boolFromPlatform(Object? value, {required String context}) {
    if (value is bool) {
      return value;
    }
    throw FormatException(
      'Expected $context to be a bool, received ${value.runtimeType}.',
      value,
    );
  }

  int _intFromPlatform(Object? value, {required String context}) {
    if (value is int) {
      return value;
    }
    throw FormatException(
      'Expected $context to be an int, received ${value.runtimeType}.',
      value,
    );
  }

  Uint8List _byteListFromPlatform(Object? response) {
    if (response == null) {
      throw const FormatException(
        'Expected a byte payload, received null. Empty values must be sent as Uint8List(0).',
      );
    }
    if (response is Uint8ClampedList) {
      return Uint8List.fromList(response);
    }
    if (response is Uint8List) {
      return Uint8List.fromList(response);
    }
    if (response is ByteData) {
      return Uint8List.fromList(
        response.buffer.asUint8List(
          response.offsetInBytes,
          response.lengthInBytes,
        ),
      );
    }
    if (response is ByteBuffer) {
      return Uint8List.fromList(response.asUint8List());
    }
    if (response is Int8List) {
      return Uint8List.fromList(
        Uint8List.view(
          response.buffer,
          response.offsetInBytes,
          response.lengthInBytes,
        ),
      );
    }
    throw FormatException(
      'Expected a typed byte payload, received ${response.runtimeType}.',
      response,
    );
  }

  Map<String, dynamic> _asStringMap(
    Object? value, {
    String context = 'platform response',
  }) {
    if (value is! Map) {
      throw FormatException(
        'Expected $context to be a map, received ${value.runtimeType}.',
        value,
      );
    }
    final result = <String, dynamic>{};
    for (final entry in value.entries) {
      final key = entry.key;
      if (key is! String) {
        throw FormatException(
          '$context contains a non-string key of type ${key.runtimeType}.',
          value,
        );
      }
      result[key] = entry.value;
    }
    return result;
  }

  void _validateGattCharacteristicPath({
    required String deviceId,
    required String serviceUuid,
    required String characteristicUuid,
  }) {
    BluetoothArgumentValidator.nonEmpty(deviceId, 'deviceId');
    BluetoothArgumentValidator.nonEmpty(serviceUuid, 'serviceUuid');
    BluetoothArgumentValidator.nonEmpty(
      characteristicUuid,
      'characteristicUuid',
    );
  }

  void _validateGattDescriptorPath({
    required String deviceId,
    required String serviceUuid,
    required String characteristicUuid,
    required String descriptorUuid,
  }) {
    _validateGattCharacteristicPath(
      deviceId: deviceId,
      serviceUuid: serviceUuid,
      characteristicUuid: characteristicUuid,
    );
    BluetoothArgumentValidator.nonEmpty(descriptorUuid, 'descriptorUuid');
  }
}
