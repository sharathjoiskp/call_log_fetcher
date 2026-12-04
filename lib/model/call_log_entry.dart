/// Represents the type of a call log entry.
enum CallType {
  /// Represents an incoming call.
  incoming,

  /// Represents an outgoing call.
  outgoing,

  /// Represents a missed call.
  missed,

  /// Represents an unknown call type.
  unknown,
}

/// Represents a single call log entry retrieved from an Android device.
class CallLogEntry {
  /// Phone number associated with the call.
  final String number;

  /// Type of call.
  final CallType callType;

  /// Date and time when the call occurred.
  final DateTime date;

  /// Duration of the call.
  final Duration duration;

  /// SIM slot associated with the call, if available.
  ///
  /// Slot numbers are exposed as 1-based values when available.
  final int? simSlot;

  /// Display name of the SIM card, if available.
  final String? simDisplayName;

  /// Carrier name associated with the SIM, if available.
  final String? simCarrierName;

  /// Additional fields returned by the Android call-log provider.
  ///
  /// Available fields vary by Android version and device manufacturer.
  /// Examples include lookup_uri, transcription, photo_uri and
  /// phone_account_address.
  final Map<String, dynamic> metadata;

  const CallLogEntry({
    required this.number,
    required this.callType,
    required this.date,
    required this.duration,
    this.simSlot,
    this.simDisplayName,
    this.simCarrierName,
    this.metadata = const {},
  });

  /// Creates a [CallLogEntry] from the native Android response.
  factory CallLogEntry.fromMap(Map<dynamic, dynamic> map) {
    const knownKeys = {
      'number',
      'callType',
      'date',
      'calledDate',
      'duration',
      'simSlot',
      'simDisplayName',
      'simCarrierName',

      // Original Android provider keys represented by typed fields.
      'sim_slot',
      'sim_display_name',
      'sim_carrier_name',
    };

    final metadata = <String, dynamic>{};

    for (final entry in map.entries) {
      final key = entry.key.toString();

      if (!knownKeys.contains(key)) {
        metadata[key] = entry.value;
      }
    }

    return CallLogEntry(
      number: map['number']?.toString() ?? '',
      callType: _mapType(map['callType']),
      date: DateTime.fromMillisecondsSinceEpoch(
        _toInt(map['date'] ?? map['calledDate']),
      ),
      duration: Duration(seconds: _toInt(map['duration'])),
      simSlot: map['simSlot'] == null ? null : _toInt(map['simSlot']),
      simDisplayName: map['simDisplayName']?.toString(),
      simCarrierName: map['simCarrierName']?.toString(),
      metadata: Map.unmodifiable(metadata),
    );
  }

  static int _toInt(dynamic value) {
    if (value is num) return value.toInt();

    return int.tryParse(value?.toString() ?? '') ?? 0;
  }

  static CallType _mapType(dynamic type) {
    if (type is num) {
      switch (type.toInt()) {
        case 1:
          return CallType.incoming;
        case 2:
          return CallType.outgoing;
        case 3:
          return CallType.missed;
        default:
          return CallType.unknown;
      }
    }

    switch (type?.toString().toLowerCase()) {
      case 'incoming':
        return CallType.incoming;
      case 'outgoing':
        return CallType.outgoing;
      case 'missed':
        return CallType.missed;
      default:
        return CallType.unknown;
    }
  }
}
