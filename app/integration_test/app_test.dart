import 'package:flutter_test/flutter_test.dart';
import 'package:integration_test/integration_test.dart';
import 'package:syncplay/main.dart' as app;

void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();

  testWidgets('App launches, shows Music screen, and opens Listen together',
      (tester) async {
    app.main();
    await tester.pumpAndSettle(const Duration(seconds: 2));

    expect(find.text('SyncPlay'), findsOneWidget);
    expect(find.text('Listen together'), findsOneWidget);

    await tester.tap(find.text('Listen together'));
    await tester.pumpAndSettle();

    expect(find.text('Start (Host)'), findsOneWidget);
    expect(find.text('Join'), findsOneWidget);
  });
}
