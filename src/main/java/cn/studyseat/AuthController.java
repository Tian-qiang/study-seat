package cn.studyseat;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import static cn.studyseat.ApiErrors.*;

@RestController
@RequestMapping("/api/auth")
class AuthController {
    record User(long id, String username, String nickname) implements Serializable {}
    record Credentials(String username, String password) {}
    record Registration(String username, String nickname, String password) {}
    private record Account(User user, String hash) {}

    private final JdbcTemplate db;
    private final BCryptPasswordEncoder passwords;
    private final StudySchedule schedule;

    AuthController(JdbcTemplate db, BCryptPasswordEncoder passwords, StudySchedule schedule) {
        this.db = db;
        this.passwords = passwords;
        this.schedule = schedule;
    }

    @PostMapping(value = "/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    User register(@RequestBody Registration body, HttpServletRequest request) {
        String username = normalize(body.username());
        String nickname = body.nickname() == null ? "" : body.nickname().strip();
        if (nickname.isEmpty() || nickname.length() > 16 || nickname.chars().anyMatch(Character::isISOControl)) {
            throw invalid("昵称需要 1 至 16 个字符");
        }
        validatePassword(body.password());
        try {
            db.update("""
                INSERT INTO app_user (username, nickname, password_hash, created_at)
                VALUES (?, ?, ?, ?)
                """, username, nickname, passwords.encode(body.password()), schedule.now());
        } catch (DuplicateKeyException duplicate) {
            throw conflict("这个用户名已注册，请登录或换一个用户名");
        }
        return signIn(request, account(username).user());
    }

    @PostMapping(value = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    User login(@RequestBody Credentials body, HttpServletRequest request) {
        String username = normalize(body.username());
        validatePassword(body.password());
        Account account = account(username);
        if (account == null || !passwords.matches(body.password(), account.hash())) {
            throw unauthorized("用户名或密码错误");
        }
        return signIn(request, account.user());
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) session.invalidate();
    }

    private Account account(String username) {
        return db.query("""
            SELECT id, username, nickname, password_hash FROM app_user WHERE username = ?
            """, (rs, i) -> new Account(new User(rs.getLong("id"), rs.getString("username"),
                rs.getString("nickname")), rs.getString("password_hash")), username)
                .stream().findFirst().orElse(null);
    }

    private static String normalize(String raw) {
        String username = raw == null ? "" : raw.strip();
        if (!username.matches("[A-Za-z0-9_]{3,24}")) {
            throw invalid("用户名需要 3 至 24 位字母、数字或下划线");
        }
        return username.toLowerCase(Locale.ROOT);
    }

    private static void validatePassword(String password) {
        if (password == null || password.length() < 8 || password.length() > 64 ||
                password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw invalid("密码需要 8 至 64 个字符，且不超过 72 个 UTF-8 字节");
        }
    }

    private static User signIn(HttpServletRequest request, User user) {
        HttpSession session = request.getSession(false);
        if (session != null) session.invalidate();
        request.getSession(true).setAttribute("user", user);
        return user;
    }

    static User current(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session == null ? null : (User) session.getAttribute("user");
    }

    static User requireUser(HttpServletRequest request) {
        User user = current(request);
        if (user == null) throw unauthorized("请先登录再操作");
        return user;
    }
}
