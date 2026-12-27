package cn.studyseat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 运行 mvn test。使用独立 H2 内存库和固定北京时间，测试不会写入实际预约数据。
 * 两项并发测试从 HTTP 控制层进入，真实执行事务、唯一索引和异常映射。
 */
@SpringBootTest(classes = {StudySeatApplication.class, StudySeatTests.TestTime.class}, properties = {
    "spring.datasource.url=jdbc:h2:mem:seat-tests;MODE=MySQL;DATABASE_TO_LOWER=TRUE;LOCK_TIMEOUT=10000",
    "spring.datasource.username=sa", "spring.datasource.password=", "app.demo=true"
})
@AutoConfigureMockMvc
class StudySeatTests {
    private static final LocalDate TODAY = LocalDate.of(2027, 3, 10);
    private static final ZoneId CHINA = ZoneId.of("Asia/Shanghai");
    private static final int WORKERS = 8;

    @TestConfiguration
    static class TestTime {
        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(TODAY.atTime(12, 0).atZone(CHINA).toInstant(), CHINA);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate db;

    private MockHttpServletRequestBuilder json(String path, Map<?, ?> body) throws Exception {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(body));
    }

    private MockHttpSession register(String username) throws Exception {
        var result = mvc.perform(json("/api/auth/register",
                        Map.of("username", username, "nickname", "测试读者", "password", "testpass1")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.nickname").value("测试读者")).andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private MockHttpServletRequestBuilder reserve(MockHttpSession session, long seat, LocalDate date, int slot)
            throws Exception {
        return json("/api/bookings", Map.of("seatId", seat, "date", date, "slot", slot)).session(session);
    }

    @Test
    void publicSeatMapAndConfig() throws Exception {
        mvc.perform(get("/api/config")).andExpect(status().isOk())
                .andExpect(jsonPath("$.database").value("H2"))
                .andExpect(jsonPath("$.today").value(TODAY.toString()))
                .andExpect(jsonPath("$.slots[0].ended").value(true))
                .andExpect(jsonPath("$.slots[1].ended").value(false));
        mvc.perform(get("/api/seats")).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(72)))
                .andExpect(jsonPath("$[0].code").value("A01"))
                .andExpect(jsonPath("$[0].window").value(true))
                .andExpect(jsonPath("$[?(@.status == 'DISABLED')]", hasSize(3)))
                .andExpect(jsonPath("$[?(@.status == 'TAKEN')]", hasSize(18)))
                .andExpect(jsonPath("$[?(@.status == 'FREE')]", hasSize(51)));
    }

    @Test
    void registrationLoginAndLogout() throws Exception {
        register("Test_Auth");
        assertThat(db.queryForObject("SELECT password_hash FROM app_user WHERE username='test_auth'", String.class))
                .startsWith("$2").isNotEqualTo("testpass1");
        mvc.perform(json("/api/auth/register",
                Map.of("username", "test_AUTH", "nickname", "读者", "password", "testpass1")))
                .andExpect(status().isConflict());
        mvc.perform(json("/api/auth/login", Map.of("username", "test_auth", "password", "badpass1")))
                .andExpect(status().isUnauthorized());
        var login = mvc.perform(json("/api/auth/login", Map.of("username", "Student", "password", "Study2027")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nickname").value("林同学"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist()).andReturn();
        var session = (MockHttpSession) login.getRequest().getSession(false);
        mvc.perform(get("/api/config").session(session)).andExpect(jsonPath("$.user.username").value("student"));
        mvc.perform(post("/api/auth/logout").session(session)).andExpect(status().isNoContent());
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void rejectsAnonymousCrossSiteOrMalformedRequests() throws Exception {
        mvc.perform(get("/api/bookings")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/bookings/3")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/logout").header("Origin", "https://outside.invalid"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/logout").header("Sec-Fetch-Site", "cross-site"))
                .andExpect(status().isForbidden());
        mvc.perform(json("/api/auth/register", Map.of("username", "ab", "nickname", "测试", "password", "short")))
                .andExpect(status().isBadRequest());
        mvc.perform(json("/api/bookings", Map.of("userId", 12, "seatId", 2)))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/seats?date=bad")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/seats?slot=4")).andExpect(status().isBadRequest());
    }

    @Test
    void validatesDateWindowSlotAndMaintenance() throws Exception {
        var reader = register("limits");
        mvc.perform(reserve(reader, 1, TODAY.minusDays(1), 1)).andExpect(status().isBadRequest());
        mvc.perform(reserve(reader, 1, TODAY.plusDays(7), 1)).andExpect(status().isBadRequest());
        mvc.perform(reserve(reader, 1, TODAY, 1)).andExpect(status().isBadRequest());
        mvc.perform(reserve(reader, 1, TODAY, 0)).andExpect(status().isBadRequest());
        mvc.perform(reserve(reader, 24, TODAY, 3)).andExpect(status().isConflict());
        mvc.perform(reserve(reader, 250, TODAY, 3)).andExpect(status().isNotFound());
        mvc.perform(reserve(reader, 1, TODAY.plusDays(6), 3)).andExpect(status().isCreated());
        mvc.perform(reserve(reader, 1, TODAY.plusDays(6), 2)).andExpect(status().isCreated());
    }

    @Test
    void onlyOwnerCanCancelAndSeatCanBeBookedAgain() throws Exception {
        LocalDate date = TODAY.plusDays(1);
        var alice = register("alice");
        var bob = register("bob");
        var booking = mvc.perform(reserve(alice, 1, date, 1)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE")).andReturn();
        long id = mapper.readTree(booking.getResponse().getContentAsByteArray()).get("id").asLong();
        String seats = "/api/seats?date=" + date + "&slot=1";
        mvc.perform(get(seats).session(alice)).andExpect(jsonPath("$[0].status").value("MINE"));
        mvc.perform(get(seats).session(bob)).andExpect(jsonPath("$[0].status").value("TAKEN"));
        mvc.perform(delete("/api/bookings/" + id).session(bob)).andExpect(status().isNotFound());
        mvc.perform(reserve(bob, 1, date, 1)).andExpect(status().isConflict());
        mvc.perform(get("/api/bookings").session(bob)).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(delete("/api/bookings/" + id).session(alice)).andExpect(status().isNoContent());
        mvc.perform(delete("/api/bookings/" + id).session(alice)).andExpect(status().isConflict());
        mvc.perform(get("/api/bookings").session(alice)).andExpect(jsonPath("$[0].status").value("CANCELLED"));
        mvc.perform(get(seats)).andExpect(jsonPath("$[0].status").value("FREE"));
        mvc.perform(reserve(bob, 1, date, 1)).andExpect(status().isCreated());
    }

    @Test
    void defaultsToTomorrowAfterClosing() {
        var clock = Clock.fixed(TODAY.atTime(LocalTime.of(22, 30)).atZone(CHINA).toInstant(), CHINA);
        var schedule = new StudySchedule(clock);
        assertThat(schedule.select(null, null)).isEqualTo(new StudySchedule.Selection(TODAY.plusDays(1), 1));
    }

    @Test
    void eightReadersRaceForOneSeat() throws Exception {
        var requests = new ArrayList<MockHttpServletRequestBuilder>();
        LocalDate date = TODAY.plusDays(2);
        for (int i = 0; i < WORKERS; i++) requests.add(reserve(register("race_" + i), 1, date, 1));
        assertSingleWinner(requests, date);
    }

    @Test
    void oneReaderRacesForEightDifferentSeats() throws Exception {
        var requests = new ArrayList<MockHttpServletRequestBuilder>();
        LocalDate date = TODAY.plusDays(3);
        var reader = register("parallel");
        var free = db.queryForList("""
            SELECT id FROM seat WHERE enabled = TRUE AND id NOT IN
            (SELECT seat_id FROM occupancy WHERE booking_date = ? AND slot_id = 1)
            ORDER BY id LIMIT 8
            """, Long.class, date);
        for (long id : free) requests.add(reserve(reader, id, date, 1));
        assertSingleWinner(requests, date);
    }

    private void assertSingleWinner(List<MockHttpServletRequestBuilder> requests, LocalDate date) throws Exception {
        assertThat(requests).hasSize(WORKERS);
        var barrier = new CyclicBarrier(WORKERS);
        var pool = Executors.newFixedThreadPool(WORKERS);
        int history = count("booking", date);
        int occupancy = count("occupancy", date);
        try {
            var results = new ArrayList<Future<MvcResult>>();
            for (var builder : requests) {
                results.add(pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return mvc.perform(builder).andReturn();
                }));
            }
            var codes = new ArrayList<Integer>();
            for (var result : results) codes.add(result.get(20, TimeUnit.SECONDS).getResponse().getStatus());
            assertThat(codes).containsExactlyInAnyOrder(201, 409, 409, 409, 409, 409, 409, 409);
            assertThat(count("booking", date)).isEqualTo(history + 1);
            assertThat(count("occupancy", date)).isEqualTo(occupancy + 1);
        } finally {
            pool.shutdownNow();
        }
    }

    private int count(String table, LocalDate date) {
        return db.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE booking_date = ? AND slot_id = 1",
                Integer.class, date);
    }
}
