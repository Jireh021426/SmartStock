
package com.smartstock.repository;

import com.smartstock.model.Employee;
import com.smartstock.model.EmployeeRole;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface EmployeeRepository
        extends JpaRepository<Employee, Long> {

    // Transfer views also read the receiver's assignment after the lookup returns.
    @EntityGraph(attributePaths = {"assignedLocation", "assignedIndependentStall"})
    Optional<Employee> findByUsername(String username);

    Optional<Employee> findByGoogleSubjectAndActiveTrue(String googleSubject);

    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE employee SET google_invite_hash = NULL, google_invite_expires_at = NULL,
                                google_invited_by = NULL WHERE id = :id AND google_invite_hash IS NOT NULL
            """, nativeQuery = true)
    void cancelGoogleInvitation(@Param("id") Long id);

    // Lock the cashier row for financial transactions.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = {"assignedLocation"})
    @Query("""
            SELECT e
            FROM Employee e
            WHERE e.username = :username
            """)
    Optional<Employee> findLockedByUsername(
            @Param("username") String username
    );

    // Admin sale entry locks the responsible cashier, preserving
    // serialization with cashier remittances and normal cashier sales.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = {"assignedLocation"})
    @Query("SELECT e FROM Employee e WHERE e.id = :id")
    Optional<Employee> findLockedById(@Param("id") Long id);

    boolean existsByUsername(String username);

    // The employee table and CSV read both assignment types outside the transaction.
    @Override
    @EntityGraph(attributePaths = {"assignedLocation", "assignedIndependentStall"})
    Page<Employee> findAll(Pageable pageable);

    // Case-insensitive name/username search.
    @EntityGraph(attributePaths = {"assignedLocation", "assignedIndependentStall"})
    @Query("""
            SELECT e FROM Employee e
            WHERE LOWER(e.fullName) LIKE CONCAT('%', :term, '%')
               OR LOWER(e.username) LIKE CONCAT('%', :term, '%')
            """)
    Page<Employee> searchByNameOrUsername(@Param("term") String term, Pageable pageable);

    // Include enum roles when the term matches any role label, e.g., "cash" => CASHIER.
    @EntityGraph(attributePaths = {"assignedLocation", "assignedIndependentStall"})
    @Query("""
            SELECT e FROM Employee e
            WHERE LOWER(e.fullName) LIKE CONCAT('%', :term, '%')
               OR LOWER(e.username) LIKE CONCAT('%', :term, '%')
               OR e.role IN :roles
            """)
    Page<Employee> searchByNameUsernameOrRole(
            @Param("term") String term,
            @Param("roles") Collection<EmployeeRole> roles,
            Pageable pageable);

    List<Employee> findByActiveTrueOrderByFullNameAsc();

    @EntityGraph(attributePaths = {"assignedLocation"})
    List<Employee> findByRole(EmployeeRole role);

    List<Employee> findByAssignedLocationId(Long locationId);

    @Query("""
            SELECT DISTINCT e
            FROM Employee e
            LEFT JOIN FETCH e.assignedLocation
            ORDER BY e.fullName ASC
            """)
    List<Employee> findAllWithAssignedLocation();

    boolean existsByAssignedIndependentStallId(Long id);
}
