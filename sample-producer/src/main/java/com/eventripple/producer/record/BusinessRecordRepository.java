package com.eventripple.producer.record;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface BusinessRecordRepository extends JpaRepository<BusinessRecord, Long> {

    List<BusinessRecord> findTop50ByOrderByIdDesc();
}