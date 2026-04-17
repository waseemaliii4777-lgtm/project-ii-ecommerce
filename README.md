# Waseem Ali Project II

Student Name: Waseem Ali  
Student ID: CC204469

## Project Chosen
Dynamic Knowledge Base & Learning Management System (LMS)

This is a complete beginner-friendly Java project that includes:

- a server-side Java application
- a relational database using H2
- JSON-based API responses
- session handling and user roles
- responsive frontend with JavaScript
- interactive quizzes with immediate feedback
- Git-ready project structure and documentation

## 1. Very Easy Run Steps

### What you need

- Windows
- Java JDK 21 already installed on this computer

### Run the project

1. Open the project folder.
2. Double-click `run.bat`
3. Your browser should open automatically at:

`http://localhost:8080`

## 2. Demo Accounts

### Student

- Username: `waseem`
- Password: `waseem123`

### Admin

- Username: `admin`
- Password: `admin123`

## 3. Project Features

### Server-Side Programming

- Java backend built with `HttpServer`
- Session-based login system
- Role-based access:
  - `STUDENT`
  - `ADMIN`

### Database

Relational tables used:

- `users`
- `courses`
- `lessons`
- `enrollments`
- `quiz_results`

These tables are linked using primary keys and foreign keys.

### Client-Side Scripting

- JavaScript loads courses and lessons without full page refresh
- quizzes are submitted with `fetch()`
- progress dashboard updates instantly after quiz submission

### Responsive Design

- mobile-friendly layout
- desktop-friendly cards and dashboard sections

## 4. API Endpoints

### Authentication

- `POST /api/login`
- `POST /api/logout`
- `GET /api/me`

### Student Data

- `GET /api/courses`
- `GET /api/courses/{id}/lessons`
- `GET /api/progress`
- `POST /api/quiz/submit`

### Admin Data

- `GET /api/admin/stats`

## 5. Example JSON

### Login Request

```json
{
  "username": "waseem",
  "password": "waseem123"
}
```

### Quiz Submission Request

```json
{
  "lessonId": 1,
  "answers": [
    "JavaScript on the frontend",
    "JSON"
  ]
}
```

### Progress Response

```json
{
  "completedLessons": 2,
  "totalLessons": 6,
  "averageScore": 100,
  "recentScores": []
}
```

## 6. Folder Structure

```text
waseem-ali-project-ii/
├── src/
├── web/
├── scripts/
├── docs/
├── data/
├── .gitignore
├── README.md
└── run.bat
```

## 7. Git Workflow

This project is ready for Git and GitHub.

Recommended commands:

```bash
git init
git checkout -b main
git checkout -b feature/lms-backend
git checkout -b feature/frontend-dashboard
git checkout -b feature/documentation
```

## 8. Important Notes

- The database is created automatically when the project starts.
- Sample data is seeded automatically.
- No extra setup is required for the demo.
- If the browser does not open, manually go to `http://localhost:8080`

## 9. Submission Files

This project includes:

- project source code
- README
- documentation files
- Word submission document

## 10. If You Need to Stop the App

- Go to the terminal window running the project
- Press `Ctrl + C`
