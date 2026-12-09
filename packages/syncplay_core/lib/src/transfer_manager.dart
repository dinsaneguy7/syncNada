import 'dart:convert';
import 'package:crypto/crypto.dart';
import 'session_state.dart';

class TransferState {
  final String sha256;
  final int totalBytes;
  final int receivedBytes;
  final bool completed;
  final bool cancelled;

  const TransferState({
    required this.sha256,
    required this.totalBytes,
    this.receivedBytes = 0,
    this.completed = false,
    this.cancelled = false,
  });

  double get progress =>
      totalBytes <= 0 ? (completed ? 1.0 : 0.0) : receivedBytes / totalBytes;
}

class TransferManager {
  static const int largeFileThresholdBytes = 50 * 1024 * 1024;

  final Set<String> _cachedHashes = {};
  final Map<String, TransferState> _transfers = {};

  bool hasCached(String sha256) => _cachedHashes.contains(sha256);

  void markCached(String sha256, int sizeBytes) {
    _cachedHashes.add(sha256);
    _transfers[sha256] = TransferState(
      sha256: sha256,
      totalBytes: sizeBytes,
      receivedBytes: sizeBytes,
      completed: true,
    );
  }

  TransferState? stateFor(String sha256) => _transfers[sha256];

  List<String> largeFileWarnings(List<SessionTrack> tracks) => tracks
      .where((t) => t.sizeBytes > largeFileThresholdBytes)
      .map(
        (t) =>
            '${t.title} is ${(t.sizeBytes / (1024 * 1024)).toStringAsFixed(1)} MB (>50 MB)',
      )
      .toList();

  TransferState beginOrResume(String sha256, int totalBytes) {
    if (_cachedHashes.contains(sha256)) {
      return _transfers[sha256]!;
    }
    final existing = _transfers[sha256];
    if (existing != null && !existing.cancelled && !existing.completed) {
      return existing;
    }
    final created = TransferState(sha256: sha256, totalBytes: totalBytes);
    _transfers[sha256] = created;
    return created;
  }

  TransferState recordChunk(String sha256, int bytesDelta) {
    final cur = _transfers[sha256];
    if (cur == null) {
      throw StateError('Unknown transfer for $sha256');
    }
    if (cur.cancelled) return cur;
    final nextBytes = (cur.receivedBytes + bytesDelta).clamp(0, cur.totalBytes);
    final done = cur.totalBytes > 0 && nextBytes >= cur.totalBytes;
    if (done) _cachedHashes.add(sha256);
    final updated = TransferState(
      sha256: sha256,
      totalBytes: cur.totalBytes,
      receivedBytes: nextBytes,
      completed: done,
    );
    _transfers[sha256] = updated;
    return updated;
  }

  void cancelExcept(Set<String> keepHashes) {
    for (final entry in _transfers.entries.toList()) {
      if (!keepHashes.contains(entry.key) && !entry.value.completed) {
        _transfers[entry.key] = TransferState(
          sha256: entry.key,
          totalBytes: entry.value.totalBytes,
          receivedBytes: entry.value.receivedBytes,
          cancelled: true,
        );
      }
    }
  }

  static String computeSha256String(String text) =>
      sha256.convert(utf8.encode(text)).toString();

  static String computeSha256Bytes(List<int> bytes) =>
      sha256.convert(bytes).toString();
}
