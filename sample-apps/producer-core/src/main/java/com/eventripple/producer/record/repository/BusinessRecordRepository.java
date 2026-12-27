package com.eventripple.producer.record.repository;

import com.eventripple.producer.record.entity.BusinessRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface BusinessRecordRepository extends JpaRepository<BusinessRecord, Long> {

    List<BusinessRecord> findTop50ByOrderByIdDesc();
}