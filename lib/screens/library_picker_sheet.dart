import 'package:flutter/material.dart';
import '../models/sync_state.dart';
import '../services/sync_bridge.dart';

class LibraryPickerSheet extends StatefulWidget {
  final SyncBridge bridge;

  const LibraryPickerSheet({super.key, required this.bridge});

  @override
  State<LibraryPickerSheet> createState() => _LibraryPickerSheetState();
}

class _LibraryPickerSheetState extends State<LibraryPickerSheet> {
  List<DeviceAudioItem> _allSongs = const [];
  final Set<String> _selectedUris = <String>{};
  String _query = '';
  bool _loading = true;
  bool _importing = false;

  @override
  void initState() {
    super.initState();
    _loadSongs();
  }

  Future<void> _loadSongs() async {
    setState(() => _loading = true);
    try {
      final items = await widget.bridge.scanDeviceMusic();
      if (mounted) {
        setState(() {
          _allSongs = items;
          _loading = false;
        });
      }
    } catch (_) {
      if (mounted) setState(() => _loading = false);
    }
  }

  String _fmtDuration(int ms) {
    final s = (ms / 1000).floor().clamp(0, 360000);
    return '${s ~/ 60}:${(s % 60).toString().padLeft(2, '0')}';
  }

  @override
  Widget build(BuildContext context) {
    final filtered = _query.trim().isEmpty
        ? _allSongs
        : _allSongs.where((item) {
            final q = _query.toLowerCase();
            return item.title.toLowerCase().contains(q) ||
                item.artist.toLowerCase().contains(q);
          }).toList();

    final allFilteredSelected =
        filtered.isNotEmpty && filtered.every((e) => _selectedUris.contains(e.uri));

    return DraggableScrollableSheet(
      expand: false,
      initialChildSize: 0.85,
      maxChildSize: 0.95,
      builder: (ctx, scrollCtrl) => Column(
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(20, 16, 12, 8),
            child: Row(
              children: [
                Expanded(
                  child: Text(
                    'Device Music (${_allSongs.length})',
                    style: Theme.of(ctx).textTheme.titleLarge,
                  ),
                ),
                TextButton.icon(
                  onPressed: _importing
                      ? null
                      : () async {
                          Navigator.of(ctx).pop();
                          await widget.bridge.pickAudioFiles();
                        },
                  icon: const Icon(Icons.folder_open),
                  label: const Text('Browse Files'),
                  style: TextButton.styleFrom(minimumSize: const Size(110, 48)),
                ),
              ],
            ),
          ),
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 6),
            child: TextField(
              decoration: const InputDecoration(
                hintText: 'Search songs or artists...',
                prefixIcon: Icon(Icons.search),
                border: OutlineInputBorder(),
                isDense: true,
              ),
              onChanged: (v) => setState(() => _query = v),
            ),
          ),
          if (!_loading && filtered.isNotEmpty)
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 4),
              child: Row(
                children: [
                  OutlinedButton.icon(
                    onPressed: () {
                      setState(() {
                        if (allFilteredSelected) {
                          for (final item in filtered) {
                            _selectedUris.remove(item.uri);
                          }
                        } else {
                          for (final item in filtered) {
                            _selectedUris.add(item.uri);
                          }
                        }
                      });
                    },
                    icon: Icon(allFilteredSelected ? Icons.deselect : Icons.select_all),
                    label: Text(allFilteredSelected ? 'Clear' : 'Select All (${filtered.length})'),
                    style: OutlinedButton.styleFrom(minimumSize: const Size(120, 48)),
                  ),
                  const Spacer(),
                  FilledButton.icon(
                    onPressed: _importing || _selectedUris.isEmpty
                        ? null
                        : () async {
                            setState(() => _importing = true);
                            await widget.bridge.queueAudioUris(_selectedUris.toList());
                            if (ctx.mounted) Navigator.of(ctx).pop();
                          },
                    icon: const Icon(Icons.playlist_add),
                    label: Text(_importing ? 'Adding...' : 'Add (${_selectedUris.length})'),
                    style: FilledButton.styleFrom(minimumSize: const Size(120, 48)),
                  ),
                ],
              ),
            ),
          const Divider(height: 1),
          Expanded(
            child: _loading
                ? const Center(child: CircularProgressIndicator())
                : filtered.isEmpty
                    ? Center(
                        child: Padding(
                          padding: const EdgeInsets.all(24),
                          child: Column(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              const Text(
                                'No songs found via MediaStore scan. Grant audio permission or use "Browse Files" to select tracks directly.',
                                textAlign: TextAlign.center,
                              ),
                              const SizedBox(height: 12),
                              FilledButton.tonalIcon(
                                onPressed: _loadSongs,
                                icon: const Icon(Icons.refresh),
                                label: const Text('Rescan Device'),
                                style: FilledButton.styleFrom(minimumSize: const Size(140, 48)),
                              ),
                            ],
                          ),
                        ),
                      )
                    : ListView.builder(
                        controller: scrollCtrl,
                        itemCount: filtered.length,
                        itemBuilder: (_, idx) {
                          final item = filtered[idx];
                          final selected = _selectedUris.contains(item.uri);
                          return CheckboxListTile(
                            value: selected,
                            onChanged: (checked) {
                              setState(() {
                                if (checked == true) {
                                  _selectedUris.add(item.uri);
                                } else {
                                  _selectedUris.remove(item.uri);
                                }
                              });
                            },
                            title: Text(item.title, maxLines: 1, overflow: TextOverflow.ellipsis),
                            subtitle: Text(
                              '${item.artist} • ${_fmtDuration(item.durationMs)}'
                              '${item.isLargeFile ? " • >50 MB" : ""}',
                            ),
                          );
                        },
                      ),
          ),
        ],
      ),
    );
  }
}
