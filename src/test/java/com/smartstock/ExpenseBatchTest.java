package com.smartstock;

import com.smartstock.repository.ExpenseRepository;
import com.smartstock.service.ReportService;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExpenseBatchTest {
    private final ExpenseRepository expenses = mock(ExpenseRepository.class);
    private final ReportService service = new ReportService(null, null, expenses, null, null, null);

    @Test
    void savesMultipleRowsWithOptionalNotesTogether() {
        assertEquals(2, service.addExpenses(List.of("Transport", "Fuel"),
                List.of("12.50", "4"), List.of("Trip, return", "")));
        verify(expenses).saveAll(anyList());
    }

    @Test
    void rejectsInvalidBatchBeforeWritingAnyRows() {
        for (String invalid : List.of("0", "-1", "0.001", "", "1000000000000", "1e3")) {
            assertThrows(IllegalArgumentException.class, () -> service.addExpenses(
                    List.of("Fuel", "Other"), List.of("10", invalid), List.of("", "")));
        }
        assertThrows(IllegalArgumentException.class, () -> service.addExpenses(
                List.of("Fuel"), List.of("10", "2"), List.of("")));
        verifyNoInteractions(expenses);
    }
}
