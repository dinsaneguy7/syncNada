class ClockSample {
  final int t1ClientNanos;
  final int t2HostNanos;
  final int t3HostNanos;
  final int t4ClientNanos;

  const ClockSample({
    required this.t1ClientNanos,
    required this.t2HostNanos,
    required this.t3HostNanos,
    required this.t4ClientNanos,
  });

  int get rttNanos =>
      (t4ClientNanos - t1ClientNanos) - (t3HostNanos - t2HostNanos);

  int get offsetNanos =>
      ((t2HostNanos - t1ClientNanos) + (t3HostNanos - t4ClientNanos)) ~/ 2;
}

class ClockEstimate {
  final int offsetNanos;
  final int bestRttNanos;
  final int uncertaintyNanos;
  final int sampleCount;
  final bool locked;

  const ClockEstimate({
    this.offsetNanos = 0,
    this.bestRttNanos = 0,
    this.uncertaintyNanos = 50000000,
    this.sampleCount = 0,
    this.locked = false,
  });

  double get offsetMs => offsetNanos / 1000000.0;
  double get bestRttMs => bestRttNanos / 1000000.0;
  double get uncertaintyMs => uncertaintyNanos / 1000000.0;
}

/// NTP-style clock synchronizer collecting >= 8 samples per batch,
/// keeping the lowest-RTT sample, and updating every 10 seconds.
class ClockSync {
  final int minBatchSize;
  final Duration resyncInterval;
  final List<ClockSample> _batch = [];
  ClockEstimate _estimate = const ClockEstimate();

  ClockSync({
    this.minBatchSize = 8,
    this.resyncInterval = const Duration(seconds: 10),
  });

  ClockEstimate get estimate => _estimate;

  void reset() {
    _batch.clear();
    _estimate = const ClockEstimate();
  }

  ClockEstimate? addSample(
    ClockSample sample, {
    int parentUncertaintyNanos = 0,
  }) {
    if (sample.rttNanos < 0 || sample.rttNanos > 2000000000) {
      return null;
    }
    _batch.add(sample);
    if (_batch.length < minBatchSize) {
      return null;
    }
    final next = computeBatch(
      _batch,
      parentUncertaintyNanos: parentUncertaintyNanos,
    );
    _batch.clear();
    _estimate = next;
    return next;
  }

  ClockEstimate computeBatch(
    List<ClockSample> samples, {
    int parentUncertaintyNanos = 0,
  }) {
    final valid = samples
        .where((s) => s.rttNanos >= 0 && s.rttNanos <= 2000000000)
        .toList()
      ..sort((a, b) => a.rttNanos.compareTo(b.rttNanos));
    if (valid.isEmpty) return _estimate;

    final lowest = valid.first;
    final delta = lowest.offsetNanos - _estimate.offsetNanos;
    final smoothedOffset = (!_estimate.locked || delta.abs() > 100000000)
        ? lowest.offsetNanos
        : _estimate.offsetNanos + (delta * 0.5).round();

    final uncertainty = (lowest.rttNanos ~/ 2) + parentUncertaintyNanos;
    return ClockEstimate(
      offsetNanos: smoothedOffset,
      bestRttNanos: lowest.rttNanos,
      uncertaintyNanos: uncertainty,
      sampleCount: valid.length,
      locked: true,
    );
  }

  int hostTimeFromLocal(int localNanos) => localNanos + _estimate.offsetNanos;

  int localTimeFromHost(int hostNanos) => hostNanos - _estimate.offsetNanos;
}
