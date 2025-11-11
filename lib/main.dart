/*
import 'package:flutter/material.dart';
import 'services/test_connection_service.dart';

void main() {
  runApp(const MyApp());
}

class MyApp extends StatefulWidget {
  const MyApp({super.key});

  @override
  State<MyApp> createState() => _MyAppState();
}

class _MyAppState extends State<MyApp> {
  final service = TestConnectionService();
  String result = "서버 연결 시도 중...";

  @override
  void initState() {
    super.initState();
    _checkPing();
  }

  Future<void> _checkPing() async {
    final res = await service.pingServer();
    setState(() => result = "서버 응답: $res");
  }

  Future<void> _checkDatabase() async {
    try {
      final res = await service.testDatabase();
      setState(() => result = "DB 응답: $res");
    } catch (e) {
      setState(() => result = "DB 연결 실패: $e");
    }
  }

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      home: Scaffold(
        appBar: AppBar(title: const Text("Ktor-DB 연동 테스트")),
        body: Center(
          child: Column(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              Text(result, style: const TextStyle(fontSize: 20)),
              const SizedBox(height: 30),
              ElevatedButton(
                onPressed: _checkDatabase,
                child: const Text("DB 연결 테스트"),
              ),
            ],
          ),
        ),
      ),
    );
  }
}


*/
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:timezone/data/latest.dart' as tz;
import 'widgets/main_navigation.dart';
import 'widgets/seizure_alert_screen.dart';
import 'utils/notification_service.dart';
import 'utils/backend_service.dart';
import 'services/medication_notification_service.dart';

void main() async {
  WidgetsFlutterBinding.ensureInitialized();

  // Timezone 초기화
  tz.initializeTimeZones();

  // 발작 예측 알림 서비스 초기화
  await NotificationService.initialize(
    onNotificationTapped: (payload) {
      debugPrint('🔔 Notification tapped with payload: $payload');
      if (payload == 'seizure_prediction') {
        debugPrint('🚀 Navigating to SeizureAlertScreen...');
        // 알림 클릭 시 발작 예측 화면으로 이동
        // GlobalKey를 통해 네비게이션 처리
        final navigator = navigatorKey.currentState;
        if (navigator != null) {
          debugPrint('✅ Navigator is available');
          navigator.push(
            MaterialPageRoute(
              builder: (context) => FutureBuilder(
                future: BackendService.fetchSeizurePrediction(),
                builder: (context, snapshot) {
                  if (snapshot.hasData) {
                    debugPrint('✅ Data loaded, showing SeizureAlertScreen');
                    return SeizureAlertScreen(
                      predictionData: snapshot.data!,
                      onSeizureConfirmed: () async {
                        await BackendService.confirmSeizureOccurred(
                          timestamp: DateTime.now(),
                          predictionRate: snapshot.data!.predictionRate,
                        );
                      },
                    );
                  } else {
                    debugPrint('⏳ Loading prediction data...');
                    return const Scaffold(
                      body: Center(child: CircularProgressIndicator()),
                    );
                  }
                },
              ),
            ),
          );
        } else {
          debugPrint('❌ Navigator is null!');
        }
      } else {
        debugPrint('ℹ️ Payload is not seizure_prediction: $payload');
      }
    },
  );

  // 복용 알림 서비스 초기화
  await MedicationNotificationService().initialize();

  runApp(const EpiCareApp());
}

// 전역 네비게이터 키 (알림 클릭 시 화면 이동용)
final GlobalKey<NavigatorState> navigatorKey = GlobalKey<NavigatorState>();

class EpiCareApp extends StatelessWidget {
  const EpiCareApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      navigatorKey: navigatorKey, // 알림 클릭 핸들링용
      title: 'Seizure시계',
      theme: ThemeData(
        colorScheme: ColorScheme.fromSeed(seedColor: const Color(0xFF5B7FFF)),
        useMaterial3: true,
      ),
      home: const MainNavigation(),
    );
  }
}
