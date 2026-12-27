package cn.studyseat;

import jakarta.annotation.PostConstruct;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@DependsOnDatabaseInitialization
class DemoData {
    private final JdbcTemplate db;
    private final TransactionTemplate transactions;
    private final StudySchedule schedule;
    private final BookingService bookings;
    private final BCryptPasswordEncoder passwords;
    private final boolean demo;

    DemoData(JdbcTemplate db, TransactionTemplate transactions, StudySchedule schedule,
             BookingService bookings, BCryptPasswordEncoder passwords, @Value("${app.demo}") boolean demo) {
        this.db = db;
        this.transactions = transactions;
        this.schedule = schedule;
        this.bookings = bookings;
        this.passwords = passwords;
        this.demo = demo;
    }

    @PostConstruct
    void initialize() {
        transactions.executeWithoutResult(tx -> {
            if (db.queryForObject("SELECT COUNT(*) FROM seat", Integer.class) == 0) {
                for (int room = 0; room < 3; room++) {
                    String letter = String.valueOf((char) ('A' + room));
                    for (int n = 1; n <= 24; n++) {
                        String code = String.format(Locale.ROOT, "%s%02d", letter, n);
                        db.update("""
                            INSERT INTO seat (id, code, room, has_power, by_window, enabled)
                            VALUES (?, ?, ?, ?, ?, ?)
                            """, room * 24 + n, code, letter, n % 3 != 0, n <= 6, n != 24);
                    }
                }
            }
            if (!demo) return;
            if (db.queryForObject("SELECT COUNT(*) FROM app_user WHERE username = 'student'", Integer.class) == 0) {
                db.update("""
                    INSERT INTO app_user (username, nickname, password_hash, created_at)
                    VALUES ('student', '林同学', ?, ?)
                    """, passwords.encode("Study2027"), schedule.now());
            }
            // 带 # 的内部账号不符合登录用户名规则，也没有可用密码。
            if (demoUsers().isEmpty()) {
                for (int i = 1; i <= 18; i++) {
                    db.update("""
                        INSERT INTO app_user (username, nickname, password_hash, created_at)
                        VALUES (?, ?, '!', ?)
                        """, "#demo" + i, "示例读者" + i, schedule.now());
                }
            }
            addUpcomingDays();
        });
    }

    @Scheduled(cron = "0 0 0 * * *", zone = "Asia/Shanghai")
    void nextDay() {
        if (demo) transactions.executeWithoutResult(tx -> addUpcomingDays());
    }

    private List<Long> demoUsers() {
        return db.queryForList("SELECT id FROM app_user WHERE username LIKE '#demo%' ORDER BY id", Long.class);
    }

    private void addUpcomingDays() {
        LocalDateTime now = schedule.now();
        LocalDate today = now.toLocalDate();
        List<Long> users = demoUsers();
        // 有预约历史的日期一律保留原样，重启后不会补回用户主动取消的座位。
        var existing = new HashSet<>(db.query("""
            SELECT DISTINCT booking_date FROM booking WHERE booking_date >= ? AND booking_date < ?
            """, (rs, row) -> rs.getObject(1, LocalDate.class), today, today.plusDays(7)));
        for (int day = 0; day < 7; day++) {
            LocalDate date = today.plusDays(day);
            if (existing.contains(date)) continue;
            for (int slot = 1; slot <= 3; slot++) {
                Random random = new Random(date.toEpochDay() * 37 + slot);
                int user = 0;
                for (int room = 0; room < 3; room++) {
                    List<Integer> numbers = new ArrayList<>();
                    for (int n = room == 0 ? 3 : 1; n <= 23; n++) numbers.add(n);
                    Collections.shuffle(numbers, random);
                    int count = 5 + Math.floorMod(date.toEpochDay() + room + slot, 3);
                    for (int i = 0; i < count; i++) {
                        long seatId = room * 24L + numbers.get(i);
                        bookings.insert(users.get(user++), seatId, date, slot, now);
                    }
                }
            }
        }
    }
}
