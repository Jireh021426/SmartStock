package com.smartstock.repository;

import com.smartstock.model.StockLot;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StockLotRepository extends JpaRepository<StockLot, Long> {}
