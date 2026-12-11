import 'dart:convert';

const int protocolVersion = 1;

enum MessageType {
  hello,
  state,
  command,
  ping,
  pong,
  fileOffer,
  fileRequest,
  fileChunk,
  roleUpdate,
  hostTransfer,
  hostVote,
  volume,
  endSession,
  error;

  static MessageType? tryParse(String? raw) {
    for (final value in values) {
      if (value.wireName == raw) return value;
    }
    return null;
  }

  String get wireName => switch (this) {
        MessageType.hello => 'hello',
        MessageType.state => 'state',
        MessageType.command => 'command',
        MessageType.ping => 'ping',
        MessageType.pong => 'pong',
        MessageType.fileOffer => 'file_offer',
        MessageType.fileRequest => 'file_request',
        MessageType.fileChunk => 'file_chunk',
        MessageType.roleUpdate => 'role_update',
        MessageType.hostTransfer => 'host_transfer',
        MessageType.hostVote => 'host_vote',
        MessageType.volume => 'volume',
        MessageType.endSession => 'end_session',
        MessageType.error => 'error',
      };
}

class ProtocolMessage {
  final int version;
  final MessageType type;
  final String sessionId;
  final int sessionEpoch;
  final int sequenceNumber;
  final String senderId;
  final int hostTimeNanos;
  final Map<String, Object?> payload;

  const ProtocolMessage({
    this.version = protocolVersion,
    required this.type,
    required this.sessionId,
    required this.sessionEpoch,
    required this.sequenceNumber,
    required this.senderId,
    required this.hostTimeNanos,
    this.payload = const {},
  });

  Map<String, Object?> toJson() => {
        'v': version,
        'type': type.wireName,
        'sessionId': sessionId,
        'epoch': sessionEpoch,
        'seq': sequenceNumber,
        'senderId': senderId,
        'hostTimeNanos': hostTimeNanos,
        'payload': payload,
      };

  String encode() => jsonEncode(toJson());

  static ProtocolMessage? tryDecode(String raw) {
    try {
      final decoded = jsonDecode(raw);
      if (decoded is! Map<String, dynamic>) return null;
      final type = MessageType.tryParse(decoded['type'] as String?);
      if (type == null) return null;
      final version = (decoded['v'] as num?)?.toInt() ?? 0;
      if (version != protocolVersion) return null;
      final sessionId = decoded['sessionId'] as String?;
      final senderId = decoded['senderId'] as String?;
      if (sessionId == null || senderId == null) return null;
      final payloadRaw = decoded['payload'];
      final payload = payloadRaw is Map<String, dynamic>
          ? Map<String, Object?>.from(payloadRaw)
          : const <String, Object?>{};
      return ProtocolMessage(
        version: version,
        type: type,
        sessionId: sessionId,
        sessionEpoch: (decoded['epoch'] as num?)?.toInt() ?? 1,
        sequenceNumber: (decoded['seq'] as num?)?.toInt() ?? 0,
        senderId: senderId,
        hostTimeNanos: (decoded['hostTimeNanos'] as num?)?.toInt() ?? 0,
        payload: payload,
      );
    } catch (_) {
      return null;
    }
  }
}
