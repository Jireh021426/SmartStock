package com.smartstock.service;

import com.smartstock.model.SecurityActivity;
import com.smartstock.repository.SecurityActivityRepository;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

@Service
public class SecurityActivityService {
    private final SecurityActivityRepository repository;

    public SecurityActivityService(SecurityActivityRepository repository) {
        this.repository = repository;
    }

    public void record(String action, String knownActor, String operation) {
        try {
            repository.save(new SecurityActivity(action, knownActor, operation,
                    LocalDateTime.now(ZoneId.of("Asia/Manila"))));
        } catch (DataAccessException failure) {
            LoggerFactory.getLogger(SecurityActivityService.class).warn("Unable to persist security event {}", action);
        }
    }
}
