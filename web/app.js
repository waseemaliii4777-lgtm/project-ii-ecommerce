const state = {
    user: null,
    courses: [],
    selectedCourseId: null
};

const loginPanel = document.getElementById("loginPanel");
const appPanel = document.getElementById("appPanel");
const adminPanel = document.getElementById("adminPanel");
const loginMessage = document.getElementById("loginMessage");
const courseList = document.getElementById("courseList");
const lessonList = document.getElementById("lessonList");
const recentScores = document.getElementById("recentScores");
const lessonsTitle = document.getElementById("lessonsTitle");

document.getElementById("loginForm").addEventListener("submit", handleLogin);
document.getElementById("logoutBtn").addEventListener("click", handleLogout);

boot();

async function boot() {
    try {
        const user = await api("/api/me");
        state.user = user;
        await loadApp();
    } catch {
        showLoggedOut();
    }
}

async function handleLogin(event) {
    event.preventDefault();
    const payload = {
        username: document.getElementById("username").value.trim(),
        password: document.getElementById("password").value.trim()
    };

    try {
        loginMessage.textContent = "Signing in...";
        state.user = await api("/api/login", "POST", payload);
        loginMessage.textContent = "";
        await loadApp();
    } catch (error) {
        loginMessage.textContent = error.message;
    }
}

async function handleLogout() {
    await api("/api/logout", "POST", {});
    state.user = null;
    state.courses = [];
    state.selectedCourseId = null;
    showLoggedOut();
}

async function loadApp() {
    showLoggedIn();
    document.getElementById("welcomeText").textContent = `Welcome, ${state.user.fullName}`;
    document.getElementById("roleText").textContent = `${state.user.role} | Student ID: ${state.user.studentId}`;
    await loadProgress();
    await loadCourses();
    if (state.user.role === "ADMIN") {
        await loadAdminStats();
    } else {
        adminPanel.classList.add("hidden");
    }
}

async function loadProgress() {
    const progress = await api("/api/progress");
    document.getElementById("completedLessons").textContent = progress.completedLessons;
    document.getElementById("totalLessons").textContent = progress.totalLessons;
    document.getElementById("averageScore").textContent = `${progress.averageScore}%`;

    if (!progress.recentScores.length) {
        recentScores.innerHTML = `<p class="empty-state">No quiz attempts yet. Open a lesson and submit a quiz.</p>`;
        return;
    }

    recentScores.innerHTML = progress.recentScores.map((item) => {
        const percent = Math.round((item.score / item.totalQuestions) * 100);
        return `
            <article class="score-card">
                <div>
                    <strong>${item.lessonTitle}</strong>
                    <p class="muted">${item.courseTitle}</p>
                </div>
                <span class="score-pill">${item.score}/${item.totalQuestions} (${percent}%)</span>
            </article>
        `;
    }).join("");
}

async function loadCourses() {
    const response = await api("/api/courses");
    state.courses = response.courses;
    courseList.innerHTML = state.courses.map((course) => `
        <article class="course-card">
            <p class="muted">${course.category}</p>
            <h4>${course.title}</h4>
            <p>${course.description}</p>
            <p class="muted">${course.completedLessons} of ${course.lessonCount} lessons completed</p>
            <div class="progress-bar">
                <span style="width: ${course.progressPercent}%"></span>
            </div>
            <button data-course-id="${course.id}">Open Course</button>
        </article>
    `).join("");

    courseList.querySelectorAll("button").forEach((button) => {
        button.addEventListener("click", async () => {
            state.selectedCourseId = Number(button.dataset.courseId);
            await loadLessons(state.selectedCourseId);
        });
    });

    if (state.courses.length) {
        state.selectedCourseId = state.selectedCourseId || state.courses[0].id;
        await loadLessons(state.selectedCourseId);
    }
}

async function loadLessons(courseId) {
    const course = state.courses.find((item) => item.id === courseId);
    lessonsTitle.textContent = course ? `${course.title} Lessons` : "Lessons";
    const response = await api(`/api/courses/${courseId}/lessons`);

    if (!response.lessons.length) {
        lessonList.innerHTML = `<p class="empty-state">No lessons found for this course.</p>`;
        return;
    }

    lessonList.innerHTML = response.lessons.map((lesson) => `
        <article class="lesson-card">
            <h4>${lesson.title}</h4>
            <p class="lesson-copy">${lesson.content}</p>
            <div class="quiz-block">
                <h5>Quick Quiz</h5>
                ${lesson.questions.map((question, index) => `
                    <div class="quiz-question">
                        <p>${index + 1}. ${question.prompt}</p>
                        ${question.options.map((option) => `
                            <label class="quiz-option">
                                <input type="radio" name="lesson-${lesson.id}-question-${index}" value="${escapeHtml(option)}">
                                <span>${option}</span>
                            </label>
                        `).join("")}
                    </div>
                `).join("")}
                <div class="quiz-actions">
                    <button data-lesson-id="${lesson.id}">Submit Quiz</button>
                </div>
                ${lesson.completed ? `<div class="result-badge">Saved score: ${lesson.score}/${lesson.totalQuestions}</div>` : ""}
                <p class="message" id="lesson-message-${lesson.id}"></p>
            </div>
        </article>
    `).join("");

    lessonList.querySelectorAll(".quiz-actions button").forEach((button) => {
        button.addEventListener("click", async () => {
            const lessonId = Number(button.dataset.lessonId);
            const lesson = response.lessons.find((item) => item.id === lessonId);
            const answers = lesson.questions.map((_, index) => {
                const selected = document.querySelector(`input[name="lesson-${lessonId}-question-${index}"]:checked`);
                return selected ? selected.value : "";
            });
            const messageEl = document.getElementById(`lesson-message-${lessonId}`);
            if (answers.some((answer) => !answer)) {
                messageEl.textContent = "Please answer every question before submitting.";
                return;
            }

            try {
                messageEl.textContent = "Saving quiz result...";
                const result = await api("/api/quiz/submit", "POST", { lessonId, answers });
                messageEl.textContent = `Saved. Score: ${result.score}/${result.totalQuestions} (${result.percent}%).`;
                await loadProgress();
                await loadCourses();
                await loadLessons(courseId);
                if (state.user.role === "ADMIN") {
                    await loadAdminStats();
                }
            } catch (error) {
                messageEl.textContent = error.message;
            }
        });
    });
}

async function loadAdminStats() {
    const stats = await api("/api/admin/stats");
    adminPanel.classList.remove("hidden");
    document.getElementById("adminStudents").textContent = stats.totalStudents;
    document.getElementById("adminCourses").textContent = stats.totalCourses;
    document.getElementById("adminLessons").textContent = stats.totalLessons;
    document.getElementById("adminSubmissions").textContent = stats.totalSubmissions;

    document.getElementById("adminStudentsTable").innerHTML = `
        <table>
            <thead>
            <tr>
                <th>Student</th>
                <th>Student ID</th>
                <th>Completed Lessons</th>
                <th>Average Score</th>
            </tr>
            </thead>
            <tbody>
            ${stats.students.map((student) => `
                <tr>
                    <td>${student.fullName}</td>
                    <td>${student.studentId}</td>
                    <td>${student.completedLessons}</td>
                    <td>${student.averageScore}%</td>
                </tr>
            `).join("")}
            </tbody>
        </table>
    `;
}

function showLoggedIn() {
    loginPanel.classList.add("hidden");
    appPanel.classList.remove("hidden");
}

function showLoggedOut() {
    loginPanel.classList.remove("hidden");
    appPanel.classList.add("hidden");
    adminPanel.classList.add("hidden");
}

async function api(url, method = "GET", body) {
    const options = {
        method,
        credentials: "include",
        headers: {}
    };

    if (body !== undefined) {
        options.headers["Content-Type"] = "application/json";
        options.body = JSON.stringify(body);
    }

    const response = await fetch(url, options);
    const data = await response.json();
    if (!response.ok) {
        throw new Error(data.error || "Request failed.");
    }
    return data;
}

function escapeHtml(value) {
    return value
        .replaceAll("&", "&amp;")
        .replaceAll("<", "&lt;")
        .replaceAll(">", "&gt;")
        .replaceAll('"', "&quot;")
        .replaceAll("'", "&#39;");
}
