package com.smartstock.repository;

import com.smartstock.model.OperationalExceptionEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface OperationalExceptionEventRepository extends JpaRepository<OperationalExceptionEvent, Long> {
    List<OperationalExceptionEvent> findByIssueKeyInOrderByIdAsc(List<String> keys);

    List<OperationalExceptionEvent> findByActionNotAndIssueDateIsNotNullOrderByIdDesc(OperationalExceptionEvent.Action action);
    List<OperationalExceptionEvent> findByActorAndActionOrderByIdAsc(String actor, OperationalExceptionEvent.Action action);
}
