import 'package:flutter/material.dart';

class SyncPlayColors {
  static const Color bg = Color(0xFF16161A);
  static const Color card = Color(0xFF222228);
  static const Color line = Color(0xFF34343C);
  static const Color text = Color(0xFFF2F2F2);
  static const Color muted = Color(0xFFA8A8B3);
  static const Color accent = Color(0xFFFF8800);
  static const Color accentText = Color(0xFF16161A);
  static const Color success = Color(0xFF22C55E);
  static const Color danger = Color(0xFFF87171);
  static const Color lockedBg = Color(0xFF2A2A31);
  static const Color lockedText = Color(0xFFA0A0AA);

  const SyncPlayColors._();
}

ThemeData buildSyncPlayTheme() {
  const scheme = ColorScheme(
    brightness: Brightness.dark,
    primary: SyncPlayColors.accent,
    onPrimary: SyncPlayColors.accentText,
    secondary: SyncPlayColors.accent,
    onSecondary: SyncPlayColors.accentText,
    error: SyncPlayColors.danger,
    onError: SyncPlayColors.bg,
    surface: SyncPlayColors.card,
    onSurface: SyncPlayColors.text,
  );

  return ThemeData(
    useMaterial3: true,
    brightness: Brightness.dark,
    colorScheme: scheme,
    scaffoldBackgroundColor: SyncPlayColors.bg,
    fontFamily: 'Inter',
    appBarTheme: const AppBarTheme(
      backgroundColor: SyncPlayColors.bg,
      foregroundColor: SyncPlayColors.text,
      elevation: 0,
    ),
    cardTheme: CardThemeData(
      color: SyncPlayColors.card,
      elevation: 0,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(14),
        side: const BorderSide(color: SyncPlayColors.line),
      ),
    ),
    dividerColor: SyncPlayColors.line,
    textTheme: const TextTheme(
      bodyLarge: TextStyle(color: SyncPlayColors.text),
      bodyMedium: TextStyle(color: SyncPlayColors.text),
      bodySmall: TextStyle(color: SyncPlayColors.muted),
      titleLarge: TextStyle(
        color: SyncPlayColors.text,
        fontWeight: FontWeight.w700,
      ),
      titleMedium: TextStyle(
        color: SyncPlayColors.text,
        fontWeight: FontWeight.w600,
      ),
    ),
  );
}
