package cn.studyseat;

import cn.studyseat.AuthController.User;
import cn.studyseat.BookingService.Booking;
import cn.studyseat.BookingService.Seat;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import static cn.studyseat.AuthController.current;
import static cn.studyseat.AuthController.requireUser;

@RestController
@RequestMapping("/api")
class BookingController {
    record Config(LocalDate today, List<StudySchedule.Slot> slots, User user, String database, boolean demo) {}
    record Reservation(Long seatId, LocalDate date, Integer slot) {}

    private final StudySchedule schedule;
    private final BookingService service;
    private final boolean demo;

    BookingController(StudySchedule schedule, BookingService service, @Value("${app.demo}") boolean demo) {
        this.schedule = schedule;
        this.service = service;
        this.demo = demo;
    }

    @GetMapping("/config")
    Config config(HttpServletRequest request) {
        LocalDateTime now = schedule.now();
        return new Config(now.toLocalDate(), schedule.slots(now), current(request), service.database(), demo);
    }

    @GetMapping("/seats")
    List<Seat> seats(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                     @RequestParam(required = false) Integer slot, HttpServletRequest request) {
        return service.seats(schedule.select(date, slot), current(request));
    }

    @GetMapping("/bookings")
    List<Booking> mine(HttpServletRequest request) {
        return service.mine(requireUser(request).id());
    }

    @PostMapping(value = "/bookings", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    Booking create(@RequestBody Reservation body, HttpServletRequest request) {
        return service.create(requireUser(request).id(), body.seatId(), body.date(), body.slot());
    }

    @DeleteMapping("/bookings/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancel(@PathVariable long id, HttpServletRequest request) {
        service.cancel(requireUser(request).id(), id);
    }
}
