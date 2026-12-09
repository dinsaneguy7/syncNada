import 'package:flutter/material.dart';
import '../models/sync_state.dart';

class HostVoteBanner extends StatelessWidget {
  final ActiveVoteModel vote;
  final String myDeviceId;
  final VoidCallback onAccept;
  final VoidCallback onReject;

  const HostVoteBanner({
    super.key,
    required this.vote,
    required this.myDeviceId,
    required this.onAccept,
    required this.onReject,
  });

  @override
  Widget build(BuildContext context) {
    final isEligible = vote.eligibleVoterIds.contains(myDeviceId);
    final remainingSec =
        ((vote.expiresAtMs - DateTime.now().millisecondsSinceEpoch) / 1000).clamp(0, 30).round();
    final progress = vote.totalEligible > 0 ? vote.acceptCount / vote.totalEligible : 0.0;

    return Card(
      margin: const EdgeInsets.all(12),
      color: Theme.of(context).colorScheme.secondaryContainer,
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                const Icon(Icons.how_to_vote, semanticLabel: 'Host vote request'),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    '${vote.requesterName} wants to become Host.',
                    style: Theme.of(context).textTheme.titleMedium?.copyWith(fontWeight: FontWeight.bold),
                  ),
                ),
                Text('${remainingSec}s'),
              ],
            ),
            const SizedBox(height: 8),
            Text('${vote.acceptCount} of ${vote.totalEligible} participants accepted.'),
            const SizedBox(height: 8),
            LinearProgressIndicator(value: progress),
            if (isEligible) ...[
              const SizedBox(height: 12),
              Row(
                mainAxisAlignment: MainAxisAlignment.end,
                children: [
                  OutlinedButton.icon(
                    onPressed: onReject,
                    icon: const Icon(Icons.close),
                    label: const Text('Reject'),
                    style: OutlinedButton.styleFrom(minimumSize: const Size(100, 48)),
                  ),
                  const SizedBox(width: 12),
                  FilledButton.icon(
                    onPressed: onAccept,
                    icon: const Icon(Icons.check),
                    label: const Text('Accept'),
                    style: FilledButton.styleFrom(minimumSize: const Size(100, 48)),
                  ),
                ],
              ),
            ],
          ],
        ),
      ),
    );
  }
}
