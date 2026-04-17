package com.waseemali.lms;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

public class Main {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Map<String, SessionUser> SESSIONS = new ConcurrentHashMap<>();
    private static final Path PROJECT_ROOT = Path.of("").toAbsolutePath();
    private static final Path WEB_ROOT = PROJECT_ROOT.resolve("web");
    private static final String JDBC_URL = "jdbc:h2:file:" + PROJECT_ROOT.resolve("data").resolve("lmsdb").toString().replace("\\", "/");

    public static void main(String[] args) throws Exception {
        Database.bootstrap();

        HttpServer server = HttpServer.create(new InetSocketAddress(8080), 0);
        server.createContext("/api", new ApiHandler());
        server.createContext("/", new StaticHandler());
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();

        System.out.println("Waseem Ali LMS is running.");
        System.out.println("Open http://localhost:8080");
        System.out.println("Student login: waseem / waseem123");
        System.out.println("Admin login: admin / admin123");
    }

    private static class ApiHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            try {
                String method = exchange.getRequestMethod();
                String path = exchange.getRequestURI().getPath().substring("/api".length());

                if (Objects.equals(path, "/login") && Objects.equals(method, "POST")) {
                    handleLogin(exchange);
                    return;
                }
                if (Objects.equals(path, "/logout") && Objects.equals(method, "POST")) {
                    handleLogout(exchange);
                    return;
                }
                if (Objects.equals(path, "/me") && Objects.equals(method, "GET")) {
                    handleMe(exchange);
                    return;
                }
                if (Objects.equals(path, "/courses") && Objects.equals(method, "GET")) {
                    handleCourses(exchange);
                    return;
                }
                if (path.matches("/courses/\\d+/lessons") && Objects.equals(method, "GET")) {
                    handleLessons(exchange);
                    return;
                }
                if (Objects.equals(path, "/progress") && Objects.equals(method, "GET")) {
                    handleProgress(exchange);
                    return;
                }
                if (Objects.equals(path, "/quiz/submit") && Objects.equals(method, "POST")) {
                    handleQuizSubmit(exchange);
                    return;
                }
                if (Objects.equals(path, "/admin/stats") && Objects.equals(method, "GET")) {
                    handleAdminStats(exchange);
                    return;
                }

                sendJson(exchange, 404, Map.of("error", "Endpoint not found."));
            } catch (UnauthorizedException ex) {
                sendJson(exchange, 401, Map.of("error", ex.getMessage()));
            } catch (ForbiddenException ex) {
                sendJson(exchange, 403, Map.of("error", ex.getMessage()));
            } catch (Exception ex) {
                ex.printStackTrace();
                sendJson(exchange, 500, Map.of("error", "Something went wrong on the server.", "details", ex.getMessage()));
            }
        }
    }

    private static class StaticHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            String rawPath = exchange.getRequestURI().getPath();
            String relativePath = "/".equals(rawPath) ? "index.html" : rawPath.substring(1);
            Path file = WEB_ROOT.resolve(relativePath).normalize();
            if (!file.startsWith(WEB_ROOT) || Files.isDirectory(file) || !Files.exists(file)) {
                file = WEB_ROOT.resolve("index.html");
            }

            byte[] content = Files.readAllBytes(file);
            Headers headers = exchange.getResponseHeaders();
            headers.add("Content-Type", contentType(file.getFileName().toString()));
            headers.add("Cache-Control", "no-cache");
            exchange.sendResponseHeaders(200, content.length);
            try (OutputStream outputStream = exchange.getResponseBody()) {
                outputStream.write(content);
            }
        }
    }

    private static void handleLogin(HttpExchange exchange) throws Exception {
        LoginRequest loginRequest = readBody(exchange, LoginRequest.class);
        if (loginRequest.username() == null || loginRequest.password() == null) {
            sendJson(exchange, 400, Map.of("error", "Username and password are required."));
            return;
        }

        try (Connection connection = Database.connect();
             PreparedStatement statement = connection.prepareStatement(
                 "SELECT id, student_id, full_name, username, role FROM users WHERE username = ? AND password = ?")) {
            statement.setString(1, loginRequest.username().trim());
            statement.setString(2, loginRequest.password().trim());

            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    sendJson(exchange, 401, Map.of("error", "Invalid username or password."));
                    return;
                }

                SessionUser user = new SessionUser(
                    resultSet.getLong("id"),
                    resultSet.getString("student_id"),
                    resultSet.getString("full_name"),
                    resultSet.getString("username"),
                    resultSet.getString("role")
                );

                String sessionId = UUID.randomUUID().toString();
                SESSIONS.put(sessionId, user);
                exchange.getResponseHeaders().add("Set-Cookie", "SESSION_ID=" + sessionId + "; Path=/; HttpOnly; SameSite=Lax");
                sendJson(exchange, 200, buildUserResponse(user));
            }
        }
    }

    private static void handleLogout(HttpExchange exchange) throws IOException {
        String sessionId = readCookie(exchange, "SESSION_ID");
        if (sessionId != null) {
            SESSIONS.remove(sessionId);
        }
        exchange.getResponseHeaders().add("Set-Cookie", "SESSION_ID=deleted; Path=/; Max-Age=0; HttpOnly; SameSite=Lax");
        sendJson(exchange, 200, Map.of("message", "Logged out successfully."));
    }

    private static void handleMe(HttpExchange exchange) throws Exception {
        SessionUser user = requireUser(exchange);
        sendJson(exchange, 200, buildUserResponse(user));
    }

    private static void handleCourses(HttpExchange exchange) throws Exception {
        SessionUser user = requireUser(exchange);
        List<Map<String, Object>> courses = new ArrayList<>();
        String sql = """
            SELECT c.id, c.title, c.description, c.category,
                   COUNT(l.id) AS lesson_count,
                   COALESCE(SUM(CASE WHEN qr.id IS NOT NULL THEN 1 ELSE 0 END), 0) AS completed_lessons
            FROM courses c
            LEFT JOIN lessons l ON l.course_id = c.id
            LEFT JOIN quiz_results qr ON qr.lesson_id = l.id AND qr.user_id = ?
            JOIN enrollments e ON e.course_id = c.id AND e.user_id = ?
            GROUP BY c.id, c.title, c.description, c.category
            ORDER BY c.id
            """;

        try (Connection connection = Database.connect();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, user.id());
            statement.setLong(2, user.id());

            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    int lessonCount = resultSet.getInt("lesson_count");
                    int completed = resultSet.getInt("completed_lessons");
                    int progress = lessonCount == 0 ? 0 : (int) Math.round((completed * 100.0) / lessonCount);

                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", resultSet.getLong("id"));
                    item.put("title", resultSet.getString("title"));
                    item.put("description", resultSet.getString("description"));
                    item.put("category", resultSet.getString("category"));
                    item.put("lessonCount", lessonCount);
                    item.put("completedLessons", completed);
                    item.put("progressPercent", progress);
                    courses.add(item);
                }
            }
        }

        sendJson(exchange, 200, Map.of("courses", courses));
    }

    private static void handleLessons(HttpExchange exchange) throws Exception {
        SessionUser user = requireUser(exchange);
        long courseId = Long.parseLong(exchange.getRequestURI().getPath().split("/")[3]);

        List<Map<String, Object>> lessons = new ArrayList<>();
        String sql = """
            SELECT l.id, l.title, l.content, l.quiz_json, l.answers_json, l.display_order,
                   qr.score, qr.total_questions, qr.submitted_at
            FROM lessons l
            JOIN enrollments e ON e.course_id = l.course_id AND e.user_id = ?
            LEFT JOIN quiz_results qr ON qr.lesson_id = l.id AND qr.user_id = ?
            WHERE l.course_id = ?
            ORDER BY l.display_order
            """;

        try (Connection connection = Database.connect();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, user.id());
            statement.setLong(2, user.id());
            statement.setLong(3, courseId);

            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    List<Map<String, Object>> questions = MAPPER.readValue(
                        resultSet.getString("quiz_json"),
                        new TypeReference<>() {
                        }
                    );
                    List<String> correctAnswers = MAPPER.readValue(
                        resultSet.getString("answers_json"),
                        new TypeReference<>() {
                        }
                    );

                    List<Map<String, Object>> safeQuestions = new ArrayList<>();
                    for (Map<String, Object> question : questions) {
                        Map<String, Object> safeQuestion = new LinkedHashMap<>();
                        safeQuestion.put("prompt", question.get("prompt"));
                        safeQuestion.put("options", question.get("options"));
                        safeQuestions.add(safeQuestion);
                    }

                    Map<String, Object> lesson = new LinkedHashMap<>();
                    lesson.put("id", resultSet.getLong("id"));
                    lesson.put("title", resultSet.getString("title"));
                    lesson.put("content", resultSet.getString("content"));
                    lesson.put("questionCount", correctAnswers.size());
                    lesson.put("questions", safeQuestions);
                    lesson.put("completed", resultSet.getObject("submitted_at") != null);

                    if (resultSet.getObject("submitted_at") != null) {
                        lesson.put("score", resultSet.getInt("score"));
                        lesson.put("totalQuestions", resultSet.getInt("total_questions"));
                        lesson.put("submittedAt", resultSet.getTimestamp("submitted_at").toLocalDateTime().toString());
                    }

                    lessons.add(lesson);
                }
            }
        }

        sendJson(exchange, 200, Map.of("lessons", lessons));
    }

    private static void handleProgress(HttpExchange exchange) throws Exception {
        SessionUser user = requireUser(exchange);
        Map<String, Object> response = new LinkedHashMap<>();
        List<Map<String, Object>> recentScores = new ArrayList<>();
        int completedLessons = 0;
        int totalLessons = 0;
        double averageScore = 0;

        try (Connection connection = Database.connect()) {
            try (PreparedStatement totals = connection.prepareStatement("""
                SELECT
                    (SELECT COUNT(*) FROM lessons l JOIN enrollments e ON e.course_id = l.course_id AND e.user_id = ?) AS total_lessons,
                    (SELECT COUNT(*) FROM quiz_results WHERE user_id = ?) AS completed_lessons,
                    (SELECT COALESCE(AVG(score * 100.0 / total_questions), 0) FROM quiz_results WHERE user_id = ?) AS average_score
                """)) {
                totals.setLong(1, user.id());
                totals.setLong(2, user.id());
                totals.setLong(3, user.id());
                try (ResultSet resultSet = totals.executeQuery()) {
                    if (resultSet.next()) {
                        totalLessons = resultSet.getInt("total_lessons");
                        completedLessons = resultSet.getInt("completed_lessons");
                        averageScore = resultSet.getDouble("average_score");
                    }
                }
            }

            try (PreparedStatement statement = connection.prepareStatement("""
                SELECT c.title AS course_title, l.title AS lesson_title, qr.score, qr.total_questions, qr.submitted_at
                FROM quiz_results qr
                JOIN lessons l ON l.id = qr.lesson_id
                JOIN courses c ON c.id = l.course_id
                WHERE qr.user_id = ?
                ORDER BY qr.submitted_at DESC
                LIMIT 6
                """)) {
                statement.setLong(1, user.id());
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("courseTitle", resultSet.getString("course_title"));
                        item.put("lessonTitle", resultSet.getString("lesson_title"));
                        item.put("score", resultSet.getInt("score"));
                        item.put("totalQuestions", resultSet.getInt("total_questions"));
                        item.put("submittedAt", resultSet.getTimestamp("submitted_at").toLocalDateTime().toString());
                        recentScores.add(item);
                    }
                }
            }
        }

        response.put("completedLessons", completedLessons);
        response.put("totalLessons", totalLessons);
        response.put("averageScore", Math.round(averageScore));
        response.put("recentScores", recentScores);
        sendJson(exchange, 200, response);
    }

    private static void handleQuizSubmit(HttpExchange exchange) throws Exception {
        SessionUser user = requireUser(exchange);
        QuizSubmission submission = readBody(exchange, QuizSubmission.class);
        if (submission.lessonId() == null || submission.answers() == null || submission.answers().isEmpty()) {
            sendJson(exchange, 400, Map.of("error", "Lesson ID and answers are required."));
            return;
        }

        try (Connection connection = Database.connect()) {
            connection.setAutoCommit(false);
            try {
                long courseId;
                List<String> correctAnswers;
                try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT l.course_id, l.answers_json
                    FROM lessons l
                    JOIN enrollments e ON e.course_id = l.course_id AND e.user_id = ?
                    WHERE l.id = ?
                    """)) {
                    statement.setLong(1, user.id());
                    statement.setLong(2, submission.lessonId());
                    try (ResultSet resultSet = statement.executeQuery()) {
                        if (!resultSet.next()) {
                            throw new ForbiddenException("This lesson is not available for this user.");
                        }
                        courseId = resultSet.getLong("course_id");
                        correctAnswers = MAPPER.readValue(resultSet.getString("answers_json"), new TypeReference<>() {
                        });
                    }
                }

                int score = 0;
                for (int i = 0; i < correctAnswers.size() && i < submission.answers().size(); i++) {
                    if (correctAnswers.get(i).equalsIgnoreCase(submission.answers().get(i))) {
                        score++;
                    }
                }

                try (PreparedStatement deleteStatement = connection.prepareStatement(
                    "DELETE FROM quiz_results WHERE user_id = ? AND lesson_id = ?")) {
                    deleteStatement.setLong(1, user.id());
                    deleteStatement.setLong(2, submission.lessonId());
                    deleteStatement.executeUpdate();
                }

                try (PreparedStatement insertStatement = connection.prepareStatement("""
                    INSERT INTO quiz_results (user_id, lesson_id, score, total_questions, submitted_at)
                    VALUES (?, ?, ?, ?, ?)
                    """)) {
                    insertStatement.setLong(1, user.id());
                    insertStatement.setLong(2, submission.lessonId());
                    insertStatement.setInt(3, score);
                    insertStatement.setInt(4, correctAnswers.size());
                    insertStatement.setTimestamp(5, Timestamp.valueOf(LocalDateTime.now()));
                    insertStatement.executeUpdate();
                }

                connection.commit();
                sendJson(exchange, 200, Map.of(
                    "message", "Quiz submitted successfully.",
                    "lessonId", submission.lessonId(),
                    "courseId", courseId,
                    "score", score,
                    "totalQuestions", correctAnswers.size(),
                    "percent", (int) Math.round(score * 100.0 / correctAnswers.size())
                ));
            } catch (Exception ex) {
                connection.rollback();
                throw ex;
            } finally {
                connection.setAutoCommit(true);
            }
        }
    }

    private static void handleAdminStats(HttpExchange exchange) throws Exception {
        SessionUser user = requireUser(exchange);
        if (!"ADMIN".equalsIgnoreCase(user.role())) {
            throw new ForbiddenException("Admin access is required.");
        }

        Map<String, Object> response = new LinkedHashMap<>();
        List<Map<String, Object>> students = new ArrayList<>();

        try (Connection connection = Database.connect()) {
            try (PreparedStatement metrics = connection.prepareStatement("""
                SELECT
                    (SELECT COUNT(*) FROM users WHERE role = 'STUDENT') AS total_students,
                    (SELECT COUNT(*) FROM courses) AS total_courses,
                    (SELECT COUNT(*) FROM lessons) AS total_lessons,
                    (SELECT COUNT(*) FROM quiz_results) AS total_submissions
                """);
                 ResultSet resultSet = metrics.executeQuery()) {
                if (resultSet.next()) {
                    response.put("totalStudents", resultSet.getInt("total_students"));
                    response.put("totalCourses", resultSet.getInt("total_courses"));
                    response.put("totalLessons", resultSet.getInt("total_lessons"));
                    response.put("totalSubmissions", resultSet.getInt("total_submissions"));
                }
            }

            try (PreparedStatement statement = connection.prepareStatement("""
                SELECT u.full_name, u.student_id,
                       COUNT(qr.id) AS completed_lessons,
                       COALESCE(AVG(qr.score * 100.0 / qr.total_questions), 0) AS average_score
                FROM users u
                LEFT JOIN quiz_results qr ON qr.user_id = u.id
                WHERE u.role = 'STUDENT'
                GROUP BY u.id, u.full_name, u.student_id
                ORDER BY u.full_name
                """)) {
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("fullName", resultSet.getString("full_name"));
                        item.put("studentId", resultSet.getString("student_id"));
                        item.put("completedLessons", resultSet.getInt("completed_lessons"));
                        item.put("averageScore", Math.round(resultSet.getDouble("average_score")));
                        students.add(item);
                    }
                }
            }
        }

        response.put("students", students);
        sendJson(exchange, 200, response);
    }

    private static SessionUser requireUser(HttpExchange exchange) throws UnauthorizedException {
        String sessionId = readCookie(exchange, "SESSION_ID");
        if (sessionId == null || !SESSIONS.containsKey(sessionId)) {
            throw new UnauthorizedException("Please log in first.");
        }
        return SESSIONS.get(sessionId);
    }

    private static String readCookie(HttpExchange exchange, String key) {
        List<String> cookieHeaders = exchange.getRequestHeaders().get("Cookie");
        if (cookieHeaders == null) {
            return null;
        }

        for (String header : cookieHeaders) {
            String[] cookies = header.split(";");
            for (String cookie : cookies) {
                String[] parts = cookie.trim().split("=", 2);
                if (parts.length == 2 && parts[0].equals(key)) {
                    return parts[1];
                }
            }
        }
        return null;
    }

    private static <T> T readBody(HttpExchange exchange, Class<T> type) throws IOException {
        try (InputStream inputStream = exchange.getRequestBody()) {
            return MAPPER.readValue(inputStream, type);
        }
    }

    private static void sendJson(HttpExchange exchange, int statusCode, Object body) throws IOException {
        byte[] json = MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes(body);
        Headers headers = exchange.getResponseHeaders();
        headers.add("Content-Type", "application/json; charset=utf-8");
        headers.add("Access-Control-Allow-Origin", "http://localhost:8080");
        headers.add("Access-Control-Allow-Credentials", "true");
        exchange.sendResponseHeaders(statusCode, json.length);
        try (OutputStream outputStream = exchange.getResponseBody()) {
            outputStream.write(json);
        }
    }

    private static String contentType(String filename) {
        if (filename.endsWith(".css")) {
            return "text/css; charset=utf-8";
        }
        if (filename.endsWith(".js")) {
            return "application/javascript; charset=utf-8";
        }
        if (filename.endsWith(".json")) {
            return "application/json; charset=utf-8";
        }
        return "text/html; charset=utf-8";
    }

    private static Map<String, Object> buildUserResponse(SessionUser user) {
        return Map.of(
            "id", user.id(),
            "studentId", user.studentId(),
            "fullName", user.fullName(),
            "username", user.username(),
            "role", user.role()
        );
    }

    private record LoginRequest(String username, String password) {
    }

    private record QuizSubmission(Long lessonId, List<String> answers) {
    }

    private record SessionUser(Long id, String studentId, String fullName, String username, String role) {
    }

    private static class UnauthorizedException extends Exception {
        UnauthorizedException(String message) {
            super(message);
        }
    }

    private static class ForbiddenException extends Exception {
        ForbiddenException(String message) {
            super(message);
        }
    }

    private static class Database {
        static Connection connect() throws Exception {
            return DriverManager.getConnection(JDBC_URL, "sa", "");
        }

        static void bootstrap() throws Exception {
            Files.createDirectories(PROJECT_ROOT.resolve("data"));
            try (Connection connection = connect();
                 Statement statement = connection.createStatement()) {
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS users (
                        id BIGINT AUTO_INCREMENT PRIMARY KEY,
                        student_id VARCHAR(50),
                        full_name VARCHAR(150) NOT NULL,
                        username VARCHAR(50) NOT NULL UNIQUE,
                        password VARCHAR(120) NOT NULL,
                        role VARCHAR(20) NOT NULL
                    )
                    """);
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS courses (
                        id BIGINT AUTO_INCREMENT PRIMARY KEY,
                        title VARCHAR(150) NOT NULL,
                        description CLOB NOT NULL,
                        category VARCHAR(100) NOT NULL
                    )
                    """);
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS lessons (
                        id BIGINT AUTO_INCREMENT PRIMARY KEY,
                        course_id BIGINT NOT NULL,
                        title VARCHAR(150) NOT NULL,
                        content CLOB NOT NULL,
                        quiz_json CLOB NOT NULL,
                        answers_json CLOB NOT NULL,
                        display_order INT NOT NULL,
                        CONSTRAINT fk_lessons_course FOREIGN KEY (course_id) REFERENCES courses(id)
                    )
                    """);
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS enrollments (
                        user_id BIGINT NOT NULL,
                        course_id BIGINT NOT NULL,
                        PRIMARY KEY (user_id, course_id),
                        CONSTRAINT fk_enrollments_user FOREIGN KEY (user_id) REFERENCES users(id),
                        CONSTRAINT fk_enrollments_course FOREIGN KEY (course_id) REFERENCES courses(id)
                    )
                    """);
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS quiz_results (
                        id BIGINT AUTO_INCREMENT PRIMARY KEY,
                        user_id BIGINT NOT NULL,
                        lesson_id BIGINT NOT NULL,
                        score INT NOT NULL,
                        total_questions INT NOT NULL,
                        submitted_at TIMESTAMP NOT NULL,
                        CONSTRAINT fk_results_user FOREIGN KEY (user_id) REFERENCES users(id),
                        CONSTRAINT fk_results_lesson FOREIGN KEY (lesson_id) REFERENCES lessons(id)
                    )
                    """);
            }

            if (isEmpty("users")) {
                seedUsers();
            }
            if (isEmpty("courses")) {
                seedCoursesAndLessons();
            }
            if (isEmpty("enrollments")) {
                seedEnrollments();
            }
        }

        private static boolean isEmpty(String tableName) throws Exception {
            try (Connection connection = connect();
                 Statement statement = connection.createStatement();
                 ResultSet resultSet = statement.executeQuery("SELECT COUNT(*) FROM " + tableName)) {
                resultSet.next();
                return resultSet.getInt(1) == 0;
            }
        }

        private static void seedUsers() throws Exception {
            try (Connection connection = connect();
                 PreparedStatement statement = connection.prepareStatement("""
                     INSERT INTO users (student_id, full_name, username, password, role)
                     VALUES (?, ?, ?, ?, ?)
                     """)) {
                insertUser(statement, "CC204469", "Waseem Ali", "waseem", "waseem123", "STUDENT");
                insertUser(statement, "CC204470", "Aisha Khan", "aisha", "aisha123", "STUDENT");
                insertUser(statement, "ADMIN-001", "System Admin", "admin", "admin123", "ADMIN");
            }
        }

        private static void insertUser(PreparedStatement statement, String studentId, String fullName, String username, String password, String role) throws Exception {
            statement.setString(1, studentId);
            statement.setString(2, fullName);
            statement.setString(3, username);
            statement.setString(4, password);
            statement.setString(5, role);
            statement.executeUpdate();
        }

        private static void seedCoursesAndLessons() throws Exception {
            try (Connection connection = connect()) {
                connection.setAutoCommit(false);
                try {
                    List<Long> courseIds = new ArrayList<>();
                    try (PreparedStatement courseStatement = connection.prepareStatement("""
                        INSERT INTO courses (title, description, category)
                        VALUES (?, ?, ?)
                        """, Statement.RETURN_GENERATED_KEYS)) {
                        courseIds.add(insertCourse(courseStatement, "Web Development Basics", "Learn how modern websites connect frontend pages, backend logic, and relational data.", "Programming"));
                        courseIds.add(insertCourse(courseStatement, "Database Design Essentials", "Understand tables, keys, relationships, and SQL queries for a learning management system.", "Database"));
                        courseIds.add(insertCourse(courseStatement, "Business Technology Project Skills", "Practice documentation, Git workflows, and user-focused software delivery.", "Project Management"));
                    }

                    try (PreparedStatement lessonStatement = connection.prepareStatement("""
                        INSERT INTO lessons (course_id, title, content, quiz_json, answers_json, display_order)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """)) {
                        insertLesson(
                            lessonStatement,
                            courseIds.get(0),
                            "Frontend and Backend Working Together",
                            """
                            In a database-driven website, the frontend handles what the user sees and clicks.
                            The backend receives requests, works with the database, and sends JSON responses back.
                            JavaScript on the page can update the screen instantly without reloading the entire browser window.
                            """,
                            List.of(
                                question("Which side usually updates the page without a full refresh?", List.of("JavaScript on the frontend", "The SQL table", "The CSS file")),
                                question("What format is commonly returned from an API?", List.of("JSON", "JPEG", "TXT"))
                            ),
                            List.of("JavaScript on the frontend", "JSON"),
                            1
                        );
                        insertLesson(
                            lessonStatement,
                            courseIds.get(0),
                            "Role-Based Access in Web Apps",
                            """
                            A secure application gives different permissions to different users.
                            In this LMS, students view courses and quizzes while admins can also review platform statistics.
                            Sessions help the server remember who is signed in after login.
                            """,
                            List.of(
                                question("What helps the server remember a logged-in user?", List.of("A session", "A font", "A screenshot")),
                                question("Who should see administrative reports?", List.of("Admins", "Every anonymous visitor", "Only the CSS engine"))
                            ),
                            List.of("A session", "Admins"),
                            2
                        );

                        insertLesson(
                            lessonStatement,
                            courseIds.get(1),
                            "Tables, Keys, and Relationships",
                            """
                            Relational databases organize data into connected tables.
                            Primary keys uniquely identify each row, while foreign keys connect related data.
                            This structure keeps the LMS data consistent and easier to query.
                            """,
                            List.of(
                                question("What type of key links one table to another?", List.of("Foreign key", "Password key", "Theme key")),
                                question("What does a primary key do?", List.of("Uniquely identifies a row", "Styles a button", "Draws a chart"))
                            ),
                            List.of("Foreign key", "Uniquely identifies a row"),
                            1
                        );
                        insertLesson(
                            lessonStatement,
                            courseIds.get(1),
                            "Using SQL for Reports",
                            """
                            SQL queries can summarize progress, average scores, and course completion.
                            Reports make a project feel more professional because they turn stored data into useful insight.
                            This project uses SQL to power both student progress and admin dashboard metrics.
                            """,
                            List.of(
                                question("What can SQL generate from stored data?", List.of("Reports", "Monitor cables", "Mouse pads")),
                                question("Why are reports useful?", List.of("They turn data into insight", "They remove databases", "They replace HTML"))
                            ),
                            List.of("Reports", "They turn data into insight"),
                            2
                        );

                        insertLesson(
                            lessonStatement,
                            courseIds.get(2),
                            "Git and Branching Basics",
                            """
                            Git tracks project history and makes it easier to work safely.
                            A feature branch lets you build one change at a time before merging it back to the main branch.
                            Meaningful commits show the evolution of the project over time.
                            """,
                            List.of(
                                question("Why use a feature branch?", List.of("To isolate work safely", "To delete the project", "To replace Java")),
                                question("What do meaningful commits show?", List.of("Project evolution", "Wi-Fi speed", "Screen brightness"))
                            ),
                            List.of("To isolate work safely", "Project evolution"),
                            1
                        );
                        insertLesson(
                            lessonStatement,
                            courseIds.get(2),
                            "User-Friendly Project Delivery",
                            """
                            A beginner-friendly project should have a clear README, simple run steps, and seeded sample data.
                            Good documentation lowers the chance of setup errors.
                            Responsive design also helps the app work on phones, tablets, and desktops.
                            """,
                            List.of(
                                question("What makes a project easier for beginners?", List.of("Clear README and simple run steps", "More hidden steps", "No documentation")),
                                question("Why use responsive design?", List.of("To support desktop and mobile screens", "To disable JavaScript", "To remove the backend"))
                            ),
                            List.of("Clear README and simple run steps", "To support desktop and mobile screens"),
                            2
                        );
                    }

                    connection.commit();
                } catch (Exception ex) {
                    connection.rollback();
                    throw ex;
                } finally {
                    connection.setAutoCommit(true);
                }
            }
        }

        private static Long insertCourse(PreparedStatement statement, String title, String description, String category) throws Exception {
            statement.setString(1, title);
            statement.setString(2, description);
            statement.setString(3, category);
            statement.executeUpdate();
            try (ResultSet resultSet = statement.getGeneratedKeys()) {
                resultSet.next();
                return resultSet.getLong(1);
            }
        }

        private static void insertLesson(
            PreparedStatement statement,
            Long courseId,
            String title,
            String content,
            List<Map<String, Object>> questions,
            List<String> answers,
            int displayOrder
        ) throws Exception {
            statement.setLong(1, courseId);
            statement.setString(2, title);
            statement.setString(3, content.strip());
            statement.setString(4, MAPPER.writeValueAsString(questions));
            statement.setString(5, MAPPER.writeValueAsString(answers));
            statement.setInt(6, displayOrder);
            statement.executeUpdate();
        }

        private static Map<String, Object> question(String prompt, List<String> options) {
            Map<String, Object> question = new LinkedHashMap<>();
            question.put("prompt", prompt);
            question.put("options", options);
            return question;
        }

        private static void seedEnrollments() throws Exception {
            try (Connection connection = connect();
                 PreparedStatement usersStatement = connection.prepareStatement("SELECT id FROM users WHERE role = 'STUDENT' ORDER BY id");
                 PreparedStatement coursesStatement = connection.prepareStatement("SELECT id FROM courses ORDER BY id");
                 ResultSet users = usersStatement.executeQuery();
                 ResultSet courses = coursesStatement.executeQuery();
                 PreparedStatement enrollStatement = connection.prepareStatement("INSERT INTO enrollments (user_id, course_id) VALUES (?, ?)")) {
                List<Long> userIds = new ArrayList<>();
                List<Long> courseIds = new ArrayList<>();
                while (users.next()) {
                    userIds.add(users.getLong("id"));
                }
                while (courses.next()) {
                    courseIds.add(courses.getLong("id"));
                }

                for (Long userId : userIds) {
                    for (Long courseId : courseIds) {
                        enrollStatement.setLong(1, userId);
                        enrollStatement.setLong(2, courseId);
                        enrollStatement.executeUpdate();
                    }
                }
            }
        }
    }
}
