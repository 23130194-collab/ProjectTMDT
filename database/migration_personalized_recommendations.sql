-- Run once on an existing MuaNgay database to persist signed-in recommendation signals.
CREATE TABLE IF NOT EXISTS recommendation_events (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL,
    event_type ENUM('VIEW', 'SEARCH') NOT NULL,
    product_id INT NULL,
    search_term VARCHAR(100) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_recommendation_user_type_time (user_id, event_type, created_at),
    INDEX idx_recommendation_product (product_id),
    CONSTRAINT fk_recommendation_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT fk_recommendation_product FOREIGN KEY (product_id) REFERENCES products(id) ON DELETE CASCADE
);
