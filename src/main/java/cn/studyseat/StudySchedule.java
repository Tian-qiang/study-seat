package cn.studyseat;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import org.springframework.stereotype.Component;

import static cn.studyseat.ApiErrors.invalid;

@Component
class StudySchedule {
    record Period(int id, String label, LocalTime start, LocalTime end) {
        Slot todayAt(LocalTime time) {
            return new Slot(id, label, start.toString(), end.toString(), !time.isBefore(end));
        }
    }
    record Slot(int id, String label, String start, String end, boolean ended) {}
    record Selection(LocalDate date, int slot) {}

    static final List<Period> PERIODS = List.of(
        new Period(1, "上午", LocalTime.of(8, 0), LocalTime.of(12, 0)),
        new Period(2, "下午", LocalTime.of(14, 0), LocalTime.of(18, 0)),
        new Period(3, "晚上", LocalTime.of(18, 30), LocalTime.of(22, 30))
    );
    private final Clock clock;

    StudySchedule(Clock clock) {
        this.clock = clock;
    }

    LocalDateTime now() {
        return LocalDateTime.now(clock).withNano(0);
    }

    List<Slot> slots(LocalDateTime now) {
        return PERIODS.stream().map(period -> period.todayAt(now.toLocalTime())).toList();
    }

    Selection select(LocalDate date, Integer slot) {
        LocalDateTime now = now();
        if (date == null && slot == null) {
            for (Period period : PERIODS) {
                if (now.toLocalTime().isBefore(period.end())) {
                    return new Selection(now.toLocalDate(), period.id());
                }
            }
            return new Selection(now.toLocalDate().plusDays(1), 1);
        }
        return validate(date == null ? now.toLocalDate() : date, slot == null ? 1 : slot, now);
    }

    Selection validate(LocalDate date, Integer slot, LocalDateTime now) {
        LocalDate today = now.toLocalDate();
        if (date == null || date.isBefore(today) || !date.isBefore(today.plusDays(7))) {
            throw invalid("请选择从今天起 7 天内的日期");
        }
        if (slot == null || slot < 1 || slot > PERIODS.size()) {
            throw invalid("请选择上午、下午或晚上");
        }
        return new Selection(date, slot);
    }

    boolean ended(LocalDate date, int slot, LocalDateTime now) {
        return !now.isBefore(date.atTime(PERIODS.get(slot - 1).end()));
    }
}
