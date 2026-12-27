-- MySQL 8.4 / H2 (MODE=MySQL). Spring 在启动时执行，可重复运行。
CREATE TABLE IF NOT EXISTS app_user (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(24) NOT NULL UNIQUE,
    nickname VARCHAR(64) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    created_at DATETIME NOT NULL
);

CREATE TABLE IF NOT EXISTS seat (
    id BIGINT PRIMARY KEY,
    code VARCHAR(8) NOT NULL UNIQUE,
    room CHAR(1) NOT NULL,
    has_power BOOLEAN NOT NULL,
    by_window BOOLEAN NOT NULL,
    enabled BOOLEAN NOT NULL
);

-- 永久保留预约和取消时间。复合候选键供下表外键引用，以免占用与预约内容不一致。
CREATE TABLE IF NOT EXISTS booking (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    seat_id BIGINT NOT NULL,
    booking_date DATE NOT NULL,
    slot_id INT NOT NULL CHECK (slot_id BETWEEN 1 AND 3),
    created_at DATETIME NOT NULL,
    cancelled_at DATETIME NULL,
    CONSTRAINT fk_booking_user FOREIGN KEY (user_id) REFERENCES app_user(id),
    CONSTRAINT fk_booking_seat FOREIGN KEY (seat_id) REFERENCES seat(id),
    CONSTRAINT uq_booking_details UNIQUE (id, user_id, seat_id, booking_date, slot_id),
    INDEX ix_user_calendar (user_id, booking_date, slot_id)
);

-- 只有未取消的预约才有占用行。两个唯一约束是并发时最终的裁判。
CREATE TABLE IF NOT EXISTS occupancy (
    booking_id BIGINT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    seat_id BIGINT NOT NULL,
    booking_date DATE NOT NULL,
    slot_id INT NOT NULL,
    CONSTRAINT uq_seat_slot UNIQUE (seat_id, booking_date, slot_id),
    CONSTRAINT uq_user_slot UNIQUE (user_id, booking_date, slot_id),
    CONSTRAINT fk_occupancy_booking
        FOREIGN KEY (booking_id, user_id, seat_id, booking_date, slot_id)
        REFERENCES booking(id, user_id, seat_id, booking_date, slot_id)
);
