import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

public class MockBackend8081 {
    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(8081), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().toString(); // query string bhi aa jayegi
            System.out.println("[" + exchange.getRemoteAddress().getAddress().getHostAddress() + "] " + exchange.getRequestMethod() + " " + path);

            String json = "{\"message\":\"Request successful\",\"path\":\"" + path + "\",\"status\":\"ok\"}";
            byte[] body = json.getBytes(StandardCharsets.UTF_8);

            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        System.out.println("Mock backend running on http://localhost:8081");

    }
}