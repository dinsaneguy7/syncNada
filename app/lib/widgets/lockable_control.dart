import 'package:flutter/material.dart';
import 'package:syncplay_core/syncplay_core.dart';
import '../theme/syncplay_theme.dart';

/// Wraps any control so every role renders the identical UI layout;
/// locked controls stay in place, dimmed (#2A2A31 / #A0A0AA), with a one-line reason.
class LockableControl extends StatelessWidget {
  final PermissionDecision decision;
  final Widget child;

  const LockableControl({
    super.key,
    required this.decision,
    required this.child,
  });

  @override
  Widget build(BuildContext context) {
    if (decision.allowed) return child;
    return Container(
      decoration: BoxDecoration(
        color: SyncPlayColors.lockedBg,
        borderRadius: BorderRadius.circular(12),
      ),
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          IgnorePointer(
            child: Opacity(opacity: 0.45, child: child),
          ),
          if (decision.lockReason != null) ...[
            const SizedBox(height: 4),
            Text(
              decision.lockReason!,
              textAlign: TextAlign.center,
              style: const TextStyle(
                color: SyncPlayColors.lockedText,
                fontSize: 12,
              ),
            ),
          ],
        ],
      ),
    );
  }
}
