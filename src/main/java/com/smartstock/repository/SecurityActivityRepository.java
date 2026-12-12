package com.smartstock.repository;

import com.smartstock.model.SecurityActivity;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SecurityActivityRepository extends JpaRepository<SecurityActivity, Long> {
    List<SecurityActivity> findTop100ByRecordedAtGreaterThanEqualOrderByRecordedAtDesc(LocalDateTime since);
}
