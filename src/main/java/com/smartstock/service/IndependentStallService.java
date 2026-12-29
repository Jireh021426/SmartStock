package com.smartstock.service;

import com.smartstock.model.*;
import com.smartstock.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class IndependentStallService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Manila");

    private final CustomerRepository customers;
    private final ProductRepository products;
    private final StockLocationRepository locations;
    private final LocationInventoryRepository locationInventories;
    private final SaleRepository sales;
    private final CreditPaymentRepository payments;
    private final StockMovementRepository movements;
    private final IndependentDeliveryDispatchRepository dispatches;
    private final EmployeeRepository employees;
    private final StockLotService stockLots;
    private final BusinessDayGuard businessDays;

    public IndependentStallService(
            CustomerRepository customers,
            ProductRepository products,
            StockLocationRepository locations,
            LocationInventoryRepository locationInventories,
            SaleRepository sales,
            CreditPaymentRepository payments,
            StockMovementRepository movements,
            IndependentDeliveryDispatchRepository dispatches,
            EmployeeRepository employees, StockLotService stockLots, BusinessDayGuard businessDays) {
        this.customers = customers;
        this.products = products;
        this.locations = locations;
        this.locationInventories = locationInventories;
        this.sales = sales;
        this.payments = payments;
        this.movements = movements;
        this.dispatches = dispatches;
        this.employees = employees;
        this.stockLots = stockLots;
        this.businessDays = businessDays;
    }

    @Transactional(readOnly = true)
    public List<Customer> stalls() {
        return customers.findByCustomerTypeOrderByNameAsc(CustomerType.INDEPENDENT_STALL);
    }

    @Transactional(readOnly = true)
    public List<Sale> deliveries() {
        return sales.findByDeliveryReferenceIsNotNullOrderBySoldAtDescIdDesc();
    }

    @Transactional(readOnly = true)
    public List<CreditPayment> collections() {
        return payments.findByCustomerCustomerTypeAndCashierIsNullOrderByPaidAtDescIdDesc(
                CustomerType.INDEPENDENT_STALL);
    }

    @Transactional(readOnly = true)
    public BigDecimal outstanding() {
        return stalls().stream().map(Customer::getBalance)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Transactional
    public void register(IndependentStallForm form) {
        if (form == null || form.getName() == null || form.getName().isBlank() ||
                form.getPhone() == null || form.getPhone().isBlank()) {
            throw new IllegalArgumentException("Stall name and contact are required");
        }
        String phone = form.getPhone().trim();
        if (customers.existsByPhone(phone)) {
            throw new IllegalArgumentException("Contact / account identifier already exists");
        }
        customers.save(new Customer(form.accountName(), phone, CustomerType.INDEPENDENT_STALL));
    }

    @Transactional
    public void removeStall(Long id) {
        Customer stall = customers.findLockedById(id)
                .orElseThrow(() -> new IllegalArgumentException("Independent stall not found"));
        if (!stall.isIndependentStall()) throw new IllegalArgumentException("Independent stall not found");
        if (stall.getBalance().signum() != 0 || sales.existsByCustomerId(id)
                || payments.existsByCustomerId(id) || dispatches.existsByCustomerId(id)
                || employees.existsByAssignedIndependentStallId(id)) {
            throw new IllegalArgumentException("Cannot remove a stall with debt, transaction history or assigned employees.");
        }
        customers.delete(stall);
        customers.flush();
    }

    @Transactional(readOnly = true)
    public Customer stall(Long id) {
        if (id == null) {
            throw new IllegalArgumentException("Independent stall not found");
        }
        Customer stall = customers.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Independent stall not found"));
        if (!stall.isIndependentStall()) {
            throw new IllegalArgumentException("Independent stall not found");
        }
        return stall;
    }

    @Transactional
    public void updateStall(Long id, IndependentStallForm form) {
        if (id == null || form == null || form.getName() == null ||
                form.getName().isBlank() || form.getName().trim().length() > 255 ||
                form.getPhone() == null || form.getPhone().isBlank() ||
                form.getPhone().trim().length() > 255) {
            throw new IllegalArgumentException("Enter a valid stall name and contact / ID");
        }
        Customer stall = customers.findLockedById(id)
                .orElseThrow(() -> new IllegalArgumentException("Independent stall not found"));
        if (!stall.isIndependentStall()) {
            throw new IllegalArgumentException("Independent stall not found");
        }
        String newPhone = form.getPhone().trim();
        if (!stall.getPhone().equals(newPhone) && customers.existsByPhone(newPhone)) {
            throw new IllegalArgumentException("Contact / account identifier is already in use");
        }
        stall.updateProfile(form.accountName(), newPhone);
        // Flush within this transaction so a concurrent unique-ID conflict is
        // caught by the controller; original transactions and debt are untouched.
        customers.saveAndFlush(stall);
    }

    @Transactional(readOnly = true)
    public List<IndependentDeliveryDispatch> dispatchHistory() {
        return dispatches.findAllByOrderByDispatchedAtDescIdDesc();
    }

    @Transactional
    public Long dispatchDelivery(Employee sender, IndependentDeliveryForm form, String note) {
        if (sender == null || !sender.isActive() || sender.getRole() != EmployeeRole.SENDER
                || sender.getAssignedLocation() == null
                || !sender.getAssignedLocation().getId().equals(form.getLocationId())) {
            throw new IllegalArgumentException("An active sender assigned to the source is required.");
        }
        if (note != null && note.trim().length() > 255) {
            throw new IllegalArgumentException("Dispatch note must be at most 255 characters.");
        }
        String requestId = validateDelivery(form);
        Product product = lockProduct(form.getProductId());
        if (dispatches.existsByRequestId(requestId) || sales.existsByDeliveryRequestId(requestId)) {
            throw new IllegalArgumentException("Delivery already submitted. Check transfer history.");
        }
        StockLocation location = deliverySource(form.getLocationId());
        Customer stall = lockStall(form.getCustomerId());
        businessDays.requireOpen(location, product, form.getBusinessDate());
        LocationInventory balance = deductDeliveryStock(product, location, form.getWeightKg().setScale(3));

        IndependentDeliveryDispatch dispatch = dispatches.saveAndFlush(
                new IndependentDeliveryDispatch(product, stall, location, sender,
                        form.getWeightKg().setScale(3), form.getPricePerKg(), requestId,
                        note == null || note.isBlank() ? null : note.trim()));
        StockMovement movement = recordDeliveryMovement(product, location, dispatch.getWeightKg(), form.getBusinessDate(),
                "Stall dispatch #" + dispatch.getId() + " to " + stall.getName(),
                MovementCategory.STOCK_TRANSFER);
        var cost = stockLots.consume(balance, balance.getStockKg().add(dispatch.getWeightKg()),
                dispatch.getWeightKg(), movement, null, null);
        dispatch.captureCost(cost.value(), cost.legacyKg());
        return dispatch.getId();
    }

    @Transactional
    public Sale confirmDelivery(String username, Long dispatchId) {
        Employee receiver = employees.findByUsername(username.toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new IllegalArgumentException("Receiver account required."));
        if (!receiver.isActive() || receiver.getRole() != EmployeeRole.RECEIVER
                || receiver.getAssignedIndependentStall() == null) {
            throw new IllegalArgumentException("An active receiver assigned to an independent stall is required.");
        }

        Long productId = dispatches.findProductIdByDispatchId(dispatchId)
                .orElseThrow(() -> new IllegalArgumentException("Stall dispatch not found."));
        Product product = lockProduct(productId);
        IndependentDeliveryDispatch dispatch = dispatches.findLockedById(dispatchId)
                .orElseThrow(() -> new IllegalArgumentException("Stall dispatch not found."));
        if (!receiver.getAssignedIndependentStall().getId().equals(dispatch.getCustomer().getId())) {
            throw new IllegalArgumentException("Receiver is not assigned to this stall.");
        }
        if (receiver.getId().equals(dispatch.getSender().getId())) {
            throw new IllegalArgumentException("Sender cannot confirm their own dispatch.");
        }
        if (dispatch.getSale() != null) {
            throw new IllegalArgumentException("This delivery has already been confirmed.");
        }

        Customer stall = lockStall(dispatch.getCustomer().getId());
        businessDays.requireOpen(dispatch.getLocation(), product, BusinessDayGuard.today());
        Sale sale = postDelivery(product, stall, dispatch.getLocation(),
                dispatch.getWeightKg(), dispatch.getPricePerKg(), LocalDate.now(BUSINESS_ZONE),
                dispatch.getRequestId());
        dispatch.applyCostTo(sale);
        dispatch.confirm(receiver, sale);
        return sale;
    }

    @Transactional
    public Sale recordDelivery(IndependentDeliveryForm form) {
        String requestId = validateDelivery(form);
        Product product = lockProduct(form.getProductId());
        if (sales.existsByDeliveryRequestId(requestId) || dispatches.existsByRequestId(requestId)) {
            throw new IllegalArgumentException("Delivery already submitted; check the delivery history before retrying");
        }

        StockLocation location = deliverySource(form.getLocationId());
        Customer stall = lockStall(form.getCustomerId());
        BigDecimal weight = form.getWeightKg().setScale(3);
        businessDays.requireOpen(location, product, form.getBusinessDate());
        LocationInventory balance = deductDeliveryStock(product, location, weight);
        Sale sale = postDelivery(product, stall, location, weight, form.getPricePerKg(),
                form.getBusinessDate(), requestId);
        StockMovement movement = recordDeliveryMovement(product, location, weight, form.getBusinessDate(),
                "SALE #" + sale.getId() + " (INDEPENDENT STALL)", MovementCategory.SALE);
        stockLots.consume(balance, balance.getStockKg().add(weight), weight, movement, sale, null);
        return sale;
    }

    private String validateDelivery(IndependentDeliveryForm form) {
        if (form == null || form.getCustomerId() == null ||
                form.getProductId() == null || form.getLocationId() == null ||
                form.getWeightKg() == null || form.getWeightKg().signum() <= 0 ||
                form.getWeightKg().scale() > 3 || form.getPricePerKg() == null ||
                form.getPricePerKg().signum() <= 0 || form.getPricePerKg().scale() > 2 ||
                form.getBusinessDate() == null ||
                form.getBusinessDate().isAfter(LocalDate.now(BUSINESS_ZONE))) {
            throw new IllegalArgumentException("Complete the delivery date, stall, product, source, quantity and price");
        }

        try {
            return UUID.fromString(form.getRequestId()).toString();
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new IllegalArgumentException("Invalid delivery submission ID");
        }
    }

    private Product lockProduct(Long productId) {
        // Stock mutations acquire the product lock before the location inventory lock.
        return products.findLockedById(productId)
                .orElseThrow(() -> new IllegalArgumentException("Product not found"));
    }

    private StockLocation deliverySource(Long locationId) {
        StockLocation location = locations.findById(locationId)
                .orElseThrow(() -> new IllegalArgumentException("Company source location not found"));
        if (!location.isActive() || "LEGACY".equalsIgnoreCase(location.getCode()) ||
                !("STORAGE".equalsIgnoreCase(location.getLocationType()) ||
                  "STALL".equalsIgnoreCase(location.getLocationType()))) {
            throw new IllegalArgumentException("Select an active company storage or stall location");
        }
        return location;
    }

    private LocationInventory deductDeliveryStock(Product product, StockLocation location, BigDecimal weight) {
        LocationInventory balance = locationInventories
                .findLockedByLocationAndProduct(location.getId(), product.getId())
                .orElseThrow(() -> new IllegalArgumentException("No stock at the selected source location"));
        if (balance.getStockKg().compareTo(weight) < 0 ||
                product.getStockKg().compareTo(weight) < 0) {
            throw new IllegalArgumentException("Insufficient company stock for this delivery");
        }
        balance.changeStock(weight.negate());
        product.changeStock(weight.negate());
        return balance;
    }

    private Customer lockStall(Long customerId) {
        Customer stall = customers.findLockedById(customerId)
                .orElseThrow(() -> new IllegalArgumentException("Independent stall not found"));
        if (!stall.isIndependentStall()) {
            throw new IllegalArgumentException("Selected account is not an independent stall");
        }
        return stall;
    }

    private Sale postDelivery(Product product, Customer stall, StockLocation location,
            BigDecimal weight, BigDecimal price, LocalDate date, String requestId) {
        Sale sale = Sale.independentDelivery(product, stall, location, weight, price, date);
        sale.assignDeliveryRequestId(requestId);
        sales.saveAndFlush(sale);
        sale.assignGeneratedDeliveryReference();
        stall.charge(sale.getTotal());
        return sale;
    }

    private StockMovement recordDeliveryMovement(Product product, StockLocation location, BigDecimal weight,
            LocalDate date, String description, MovementCategory category) {
        StockMovement movement = new StockMovement(product, MovementType.STOCK_OUT, weight, description);
        movement.assignLocation(location);
        movement.assignCategory(category);
        movement.assignBusinessDate(date);
        return movements.save(movement);
    }

    @Transactional
    public void recordPayment(IndependentPaymentForm form) {
        if (form == null || form.getCustomerId() == null || form.getAmount() == null ||
                form.getAmount().signum() <= 0 || form.getAmount().scale() > 2 ||
                form.getBusinessDate() == null ||
                form.getBusinessDate().isAfter(LocalDate.now(BUSINESS_ZONE)) ||
                form.getMethod() == null || form.getMethod() == PaymentMethod.CREDIT) {
            throw new IllegalArgumentException("Select a stall, Cash/GCash, date and positive payment");
        }
        String requestId;
        try {
            requestId = UUID.fromString(form.getRequestId()).toString();
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Valid payment request ID required");
        }
        // Serialize changes to each customer balance before checking request-id reuse.
        Customer stall = customers.findLockedById(form.getCustomerId())
                .orElseThrow(() -> new IllegalArgumentException("Independent stall not found"));
        if (!stall.isIndependentStall()) {
            throw new IllegalArgumentException("Selected account is not an independent stall");
        }
        if (payments.findByRequestId(requestId).isPresent()) {
            throw new IllegalArgumentException("Payment was already submitted; check payment history");
        }
        stall.pay(form.getAmount());
        CreditPayment payment = new CreditPayment(stall, form.getAmount(), form.getMethod());
        // A null cashier distinguishes independent collections from cashiers' remittances.
        payment.assignRequestId(requestId);
        payment.assignBusinessDate(form.getBusinessDate());
        payments.saveAndFlush(payment);
    }
}
