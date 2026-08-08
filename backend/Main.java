import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpExchange;

import java.io.OutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.io.File;

public class Main {
    private static Map<String, String> users = new java.util.concurrent.ConcurrentHashMap<>(); // username -> password
    private static Map<String, String> tokens = new java.util.concurrent.ConcurrentHashMap<>(); // token -> username

    static class Task {
        String id;
        String title;
        String description;
        String status;
        String username;

        public Task(String id, String title, String description, String status, String username) {
            this.id = id;
            this.title = title;
            this.description = description;
            this.status = status;
            this.username = username;
        }

        public String toJson() {
            return String.format("{\"id\":\"%s\", \"title\":\"%s\", \"description\":\"%s\", \"status\":\"%s\"}",
                    escape(id), escape(title), escape(description), escape(status));
        }

        private String escape(String s) {
            if (s == null)
                return "";
            return s.replace("\"", "\\\"").replace("\n", "\\n");
        }
    }

    private static List<Task> tasks = new java.util.concurrent.CopyOnWriteArrayList<>();
    public static volatile long dataVersion = 1;
    public static final Object versionLock = new Object();

    public static void main(String[] args) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(8080), 0);

        server.createContext("/api/register", new RegisterHandler());
        server.createContext("/api/login", new LoginHandler());
        server.createContext("/api/tasks", new TasksHandler());
        server.createContext("/", new StaticHandler());

        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        System.out.println("Server started on http://localhost:8080");
    }

    private static void sendResponse(HttpExchange exchange, int statusCode, String response) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type, Authorization");

        if (response == null)
            response = "";
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(statusCode, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            OutputStream os = exchange.getResponseBody();
            os.write(bytes);
            os.close();
        }
    }

    private static void handleOptions(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type, Authorization");
        exchange.sendResponseHeaders(204, -1);
    }

    private static String getBody(HttpExchange exchange) throws IOException {
        InputStream is = exchange.getRequestBody();
        Scanner s = new Scanner(is, "UTF-8").useDelimiter("\\A");
        return s.hasNext() ? s.next() : "";
    }

    private static String extractJsonField(String json, String field) {
        String search = "\"" + field + "\"";
        int idx = json.indexOf(search);
        if (idx == -1)
            return null;
        int colonIdx = json.indexOf(":", idx);
        int startQuote = json.indexOf("\"", colonIdx);
        int endQuote = json.indexOf("\"", startQuote + 1);
        if (startQuote != -1 && endQuote != -1) {
            return json.substring(startQuote + 1, endQuote);
        }
        return null;
    }

    private static String getUsernameFromToken(HttpExchange exchange) {
        String authHeader = exchange.getRequestHeaders().getFirst("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7);
            return tokens.get(token);
        }
        return null;
    }

    static class RegisterHandler implements HttpHandler {
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equals(exchange.getRequestMethod())) {
                handleOptions(exchange);
                return;
            }
            if (!"POST".equals(exchange.getRequestMethod())) {
                sendResponse(exchange, 405, "{}");
                return;
            }

            String body = getBody(exchange);
            String username = extractJsonField(body, "username");
            String password = extractJsonField(body, "password");

            if (username != null && password != null && !users.containsKey(username)) {
                users.put(username, password);
                sendResponse(exchange, 200, "{\"success\":true}");
            } else {
                sendResponse(exchange, 400, "{\"error\":\"Username taken or invalid data\"}");
            }
        }
    }

    static class LoginHandler implements HttpHandler {
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equals(exchange.getRequestMethod())) {
                handleOptions(exchange);
                return;
            }
            if (!"POST".equals(exchange.getRequestMethod())) {
                sendResponse(exchange, 405, "{}");
                return;
            }

            String body = getBody(exchange);
            String username = extractJsonField(body, "username");
            String password = extractJsonField(body, "password");

            if (username != null && password != null && password.equals(users.get(username))) {
                String token = UUID.randomUUID().toString();
                tokens.put(token, username);
                sendResponse(exchange, 200, "{\"token\":\"" + token + "\"}");
            } else {
                sendResponse(exchange, 401, "{\"error\":\"Invalid credentials\"}");
            }
        }
    }

    static class TasksHandler implements HttpHandler {
        public void handle(HttpExchange exchange) throws IOException {
            if ("OPTIONS".equals(exchange.getRequestMethod())) {
                handleOptions(exchange);
                return;
            }

            String username = getUsernameFromToken(exchange);
            if (username == null) {
                sendResponse(exchange, 401, "{\"error\":\"Unauthorized\"}");
                return;
            }

            String method = exchange.getRequestMethod();
            if ("GET".equals(method)) {
                String query = exchange.getRequestURI().getQuery();
                if (query != null && query.contains("version=")) {
                    long clientVersion = Long.parseLong(query.split("version=")[1].split("&")[0]);
                    long start = System.currentTimeMillis();
                    synchronized (versionLock) {
                        while (dataVersion <= clientVersion && (System.currentTimeMillis() - start) < 25000) {
                            try {
                                long waitTime = 25000 - (System.currentTimeMillis() - start);
                                if (waitTime > 0) {
                                    versionLock.wait(waitTime);
                                }
                            } catch (InterruptedException e) {
                            }
                        }
                    }
                }
                List<String> userTasks = new ArrayList<>();
                for (Task t : tasks) {
                    if (t.username.equals(username)) {
                        userTasks.add(t.toJson());
                    }
                }
                String jsonArr = "[" + String.join(",", userTasks) + "]";
                sendResponse(exchange, 200, "{\"version\":" + dataVersion + ",\"tasks\":" + jsonArr + "}");

            } else if ("POST".equals(method)) {
                String body = getBody(exchange);
                String title = extractJsonField(body, "title");
                String desc = extractJsonField(body, "description");
                if (title != null) {
                    Task t = new Task(UUID.randomUUID().toString(), title, desc == null ? "" : desc, "todo", username);
                    tasks.add(t);
                    synchronized (versionLock) {
                        dataVersion++;
                        versionLock.notifyAll();
                    }
                    sendResponse(exchange, 201, t.toJson());
                } else {
                    sendResponse(exchange, 400, "{\"error\":\"Missing title\"}");
                }

            } else if ("PUT".equals(method)) {
                String body = getBody(exchange);
                String id = extractJsonField(body, "id");
                String status = extractJsonField(body, "status");
                String title = extractJsonField(body, "title");
                String desc = extractJsonField(body, "description");

                boolean updated = false;
                for (Task t : tasks) {
                    if (t.id.equals(id) && t.username.equals(username)) {
                        if (status != null)
                            t.status = status;
                        if (title != null)
                            t.title = title;
                        if (desc != null)
                            t.description = desc;
                        updated = true;
                        synchronized (versionLock) {
                            dataVersion++;
                            versionLock.notifyAll();
                        }
                        sendResponse(exchange, 200, t.toJson());
                        break;
                    }
                }
                if (!updated)
                    sendResponse(exchange, 404, "{\"error\":\"Not found\"}");

            } else if ("DELETE".equals(method)) {
                String path = exchange.getRequestURI().getPath(); // /api/tasks/ID or query param
                String query = exchange.getRequestURI().getQuery();
                String tempId = null;
                if (query != null && query.contains("id=")) {
                    tempId = query.split("id=")[1].split("&")[0];
                }
                final String id = tempId;
                final String fUsername = username;

                boolean removed = tasks.removeIf(t -> t.id.equals(id) && t.username.equals(fUsername));
                if (removed) {
                    synchronized (versionLock) {
                        dataVersion++;
                        versionLock.notifyAll();
                    }
                    sendResponse(exchange, 200, "{\"success\":true}");
                } else {
                    sendResponse(exchange, 404, "{\"error\":\"Not found\"}");
                }
            } else {
                sendResponse(exchange, 405, "{}");
            }
        }
    }

    static class StaticHandler implements HttpHandler {
        public void handle(HttpExchange exchange) throws IOException {
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/"))
                path = "/index.html";

            File file = new File("frontend" + path);
            if (file.exists() && !file.isDirectory()) {
                String contentType = "text/plain";
                if (path.endsWith(".html"))
                    contentType = "text/html";
                else if (path.endsWith(".css"))
                    contentType = "text/css";
                else if (path.endsWith(".js"))
                    contentType = "application/javascript";

                exchange.getResponseHeaders().set("Content-Type", contentType);
                byte[] bytes = Files.readAllBytes(file.toPath());
                exchange.sendResponseHeaders(200, bytes.length);
                OutputStream os = exchange.getResponseBody();
                os.write(bytes);
                os.close();
            } else {
                String response = "404 Not Found";
                exchange.sendResponseHeaders(404, response.length());
                OutputStream os = exchange.getResponseBody();
                os.write(response.getBytes());
                os.close();
            }
        }
    }
}
