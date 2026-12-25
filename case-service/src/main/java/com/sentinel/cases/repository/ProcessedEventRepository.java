package com.sentinel.cases.repository;

import com.sentinel.cases.domain.ProcessedEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProcessedEventRepository extends JpaRepository<ProcessedEvent, String> {

    /**
     * Claims an event id. Returns 1 the first time, 0 if it was already claimed. The database decides
     * atomically, so two consumer threads racing on the same id cannot both get 1.
     */
    @Modifying
    @Query(nativeQuery = true, value = "INSERT INTO processed_event (event_id) VALUES (:eventId) ON CONFLICT DO NOTHING")
    int claim(@Param("eventId") String eventId);
}
