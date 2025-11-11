import 'package:http/http.dart' as http;
import '../config.dart';

class TestConnectionService {
  final String baseUrl = AppConfig.baseUrl;

  Future<String> pingServer() async {
    final response = await http.get(Uri.parse("$baseUrl/ping"));
    if (response.statusCode == 200) {
      return response.body; // pong
    } else {
      return "error: ${response.statusCode}";
    }
  }

  Future<String> testDatabase() async {
    final response = await http.get(Uri.parse("${AppConfig.baseUrl}/test-db"));
    return response.body;
  }
}
