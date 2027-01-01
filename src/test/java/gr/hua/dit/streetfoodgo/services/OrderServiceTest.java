package gr.hua.dit.streetfoodgo.services;

import gr.hua.dit.streetfoodgo.controllers.HealthController;
import gr.hua.dit.streetfoodgo.dtos.OrderItemRequestDto;
import gr.hua.dit.streetfoodgo.dtos.OrderRequestDto;
import gr.hua.dit.streetfoodgo.dtos.OrderResponseDto;
import gr.hua.dit.streetfoodgo.dtos.OrderStatusUpdateRequestDto;
import gr.hua.dit.streetfoodgo.exceptions.BusinessRuleException;
import gr.hua.dit.streetfoodgo.exceptions.ExternalServiceException;
import gr.hua.dit.streetfoodgo.exceptions.ExternalServiceException.FailureType;
import gr.hua.dit.streetfoodgo.exceptions.UnauthorizedActionException;
import gr.hua.dit.streetfoodgo.models.DeliveryType;
import gr.hua.dit.streetfoodgo.models.OrderStatus;
import gr.hua.dit.streetfoodgo.models.Product;
import gr.hua.dit.streetfoodgo.models.Role;
import gr.hua.dit.streetfoodgo.models.Store;
import gr.hua.dit.streetfoodgo.models.User;
import gr.hua.dit.streetfoodgo.ports.DeliveryEstimate;
import gr.hua.dit.streetfoodgo.ports.DeliveryPort;
import gr.hua.dit.streetfoodgo.ports.DispatchResult;
import gr.hua.dit.streetfoodgo.repositories.OrderRepository;
import gr.hua.dit.streetfoodgo.repositories.ProductRepository;
import gr.hua.dit.streetfoodgo.repositories.StoreRepository;
import gr.hua.dit.streetfoodgo.repositories.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@SpringBootTest
class OrderServiceTest {

    @Autowired
    private OrderService orderService;

    @Autowired
    private HealthController healthController;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private StoreRepository storeRepository;

    @Autowired
    private UserRepository userRepository;

    @PersistenceContext
    private EntityManager entityManager;

    @MockitoBean
    private DeliveryPort deliveryPort;

    private User owner;
    private User customer;
    private Store openStore;
    private Product availableBurger;
    private Product unavailableFries;

    @BeforeEach
    void setUp() {
        orderRepository.deleteAll();
        productRepository.deleteAll();
        storeRepository.deleteAll();
        userRepository.deleteAll();

        owner = createUser("owner@test.gr", "Ιδιοκτήτης Test", Role.OWNER, null);
        customer = createUser("customer@test.gr", "Πελάτης Test", Role.CUSTOMER, "Θησέως 50, Καλλιθέα");

        openStore = createStore(owner, "Street Burger", true, new BigDecimal("10.00"));
        availableBurger = createProduct(openStore, "Classic Burger", new BigDecimal("5.00"), true);
        unavailableFries = createProduct(openStore, "Special Fries", new BigDecimal("3.50"), false);

        when(deliveryPort.estimate(anyLong(), anyString()))
                .thenAnswer(inv -> new DeliveryEstimate(
                        inv.getArgument(0),
                        inv.getArgument(1),
                        new BigDecimal("2.00"),
                        25
                ));

        when(deliveryPort.dispatch(anyLong(), anyString(), anyString()))
                .thenAnswer(inv -> new DispatchResult(
                        "TRK-TEST1234",
                        inv.getArgument(0),
                        "ASSIGNED",
                        "2026-12-27T12:00:00Z"
                ));
    }

    @Test
    @DisplayName("Κανόνας 5: Έγκυρη παραγγελία Delivery αποθηκεύεται με κόστος παράδοσης και κλειδώνει την τιμή")
    void createOrder_ValidDeliveryOrder_SavesOrderAndLocksPrice() {
        OrderRequestDto request = new OrderRequestDto(
                openStore.getId(),
                DeliveryType.DELIVERY,
                "Συγγρού 120, Αθήνα",
                List.of(new OrderItemRequestDto(availableBurger.getId(), 2))
        );

        OrderResponseDto created = orderService.createOrder(customer.getId(), request);

        assertNotNull(created.id());
        assertEquals(OrderStatus.PENDING, created.status());
        assertEquals(DeliveryType.DELIVERY, created.deliveryType());
        assertEquals("Συγγρού 120, Αθήνα", created.deliveryAddress());
        assertEquals(0, new BigDecimal("2.00").compareTo(created.deliveryFee()));
        assertEquals(25, created.estimatedDeliveryMinutes());
        assertEquals(0, new BigDecimal("12.00").compareTo(created.totalAmount()));
        assertEquals(1, created.items().size());
        assertEquals(0, new BigDecimal("5.00").compareTo(created.items().get(0).unitPrice()));

        availableBurger.setPrice(new BigDecimal("9.00"));
        productRepository.save(availableBurger);

        OrderResponseDto reloaded = orderService.getOrderById(created.id(), customer.getId());
        assertEquals(0, new BigDecimal("5.00").compareTo(reloaded.items().get(0).unitPrice()));
        assertEquals(0, new BigDecimal("10.00").compareTo(reloaded.items().get(0).subtotal()));
        assertEquals(0, new BigDecimal("12.00").compareTo(reloaded.totalAmount()));
    }

    @Test
    @DisplayName("Κανόνας 1: Κλειστό κατάστημα απορρίπτει νέα παραγγελία")
    void createOrder_WhenStoreIsClosed_ThrowsBusinessRuleExceptionAndSavesNothing() {
        Store closedStore = createStore(owner, "Closed Souvlaki", false, new BigDecimal("8.00"));
        Product souvlaki = createProduct(closedStore, "Καλαμάκι Χοιρινό", new BigDecimal("2.50"), true);

        OrderRequestDto request = new OrderRequestDto(
                closedStore.getId(),
                DeliveryType.PICKUP,
                null,
                List.of(new OrderItemRequestDto(souvlaki.getId(), 4))
        );

        assertThrows(BusinessRuleException.class,
                () -> orderService.createOrder(customer.getId(), request));

        assertEquals(0, orderRepository.count());
        assertEquals(0L, countOrderItems());
    }

    @Test
    @DisplayName("Κανόνας 2: Παραγγελία Delivery κάτω από το ελάχιστο ποσό απορρίπτεται")
    void createOrder_DeliveryBelowMinimumAmount_ThrowsBusinessRuleExceptionAndSavesNothing() {
        OrderRequestDto request = new OrderRequestDto(
                openStore.getId(),
                DeliveryType.DELIVERY,
                "Συγγρού 120",
                List.of(new OrderItemRequestDto(availableBurger.getId(), 1))
        );

        assertThrows(BusinessRuleException.class,
                () -> orderService.createOrder(customer.getId(), request));

        assertEquals(0, orderRepository.count());
        assertEquals(0L, countOrderItems());
        verifyNoInteractions(deliveryPort);
    }

    @Test
    @DisplayName("Κανόνας 2: Παραγγελία Pickup κάτω από το ελάχιστο ποσό επιτρέπεται χωρίς εξωτερικό API")
    void createOrder_PickupBelowMinimumAmount_Succeeds() {
        OrderRequestDto request = new OrderRequestDto(
                openStore.getId(),
                DeliveryType.PICKUP,
                null,
                List.of(new OrderItemRequestDto(availableBurger.getId(), 1))
        );

        OrderResponseDto created = orderService.createOrder(customer.getId(), request);

        assertEquals(DeliveryType.PICKUP, created.deliveryType());
        assertNull(created.deliveryAddress());
        assertEquals(0, BigDecimal.ZERO.compareTo(created.deliveryFee()));
        assertNull(created.estimatedDeliveryMinutes());
        assertEquals(0, new BigDecimal("5.00").compareTo(created.totalAmount()));
        assertEquals(1, orderRepository.count());
        assertEquals(1L, countOrderItems());
        verifyNoInteractions(deliveryPort);
    }

    @Test
    @DisplayName("Κανόνας 4 & @Transactional: Αν ένα προϊόν είναι μη διαθέσιμο δεν μένει καμία εγγραφή")
    void createOrder_WhenSecondItemUnavailable_SavesNoOrderOrItems() {
        OrderRequestDto request = new OrderRequestDto(
                openStore.getId(),
                DeliveryType.DELIVERY,
                "Συγγρού 120",
                List.of(
                        new OrderItemRequestDto(availableBurger.getId(), 2),
                        new OrderItemRequestDto(unavailableFries.getId(), 1)
                )
        );

        assertThrows(BusinessRuleException.class,
                () -> orderService.createOrder(customer.getId(), request));

        assertEquals(0, orderRepository.count());
        assertEquals(0L, countOrderItems());
    }

    @Test
    @DisplayName("Delivery χρησιμοποιεί την αποθηκευμένη διεύθυνση πελάτη όταν δεν σταλεί νέα")
    void createOrder_DeliveryUsesCustomerDefaultAddress_WhenRequestAddressBlank() {
        OrderRequestDto request = new OrderRequestDto(
                openStore.getId(),
                DeliveryType.DELIVERY,
                "   ",
                List.of(new OrderItemRequestDto(availableBurger.getId(), 2))
        );

        OrderResponseDto created = orderService.createOrder(customer.getId(), request);

        assertEquals("Θησέως 50, Καλλιθέα", created.deliveryAddress());
    }

    @Test
    @DisplayName("Delivery χωρίς καμία διαθέσιμη διεύθυνση απορρίπτεται")
    void createOrder_DeliveryWithoutAnyAddress_ThrowsBusinessRuleException() {
        User customerNoAddress = createUser("noaddr@test.gr", "Χωρίς Διεύθυνση", Role.CUSTOMER, null);

        OrderRequestDto request = new OrderRequestDto(
                openStore.getId(),
                DeliveryType.DELIVERY,
                null,
                List.of(new OrderItemRequestDto(availableBurger.getId(), 2))
        );

        assertThrows(BusinessRuleException.class,
                () -> orderService.createOrder(customerNoAddress.getId(), request));

        assertEquals(0, orderRepository.count());
    }

    @Test
    @DisplayName("Κανόνας 3 & POST /dispatch: Επιτυχής αποστολή αποθηκεύει trackingId και κλειδώνει την παραγγελία")
    void cancelAndUpdateOrder_WhenOutForDelivery_EnforcesImmutability() {
        OrderRequestDto request = new OrderRequestDto(
                openStore.getId(),
                DeliveryType.DELIVERY,
                "Συγγρού 120",
                List.of(new OrderItemRequestDto(availableBurger.getId(), 2))
        );

        Long orderId = orderService.createOrder(customer.getId(), request).id();

        orderService.updateOrderStatus(orderId, owner.getId(), new OrderStatusUpdateRequestDto(OrderStatus.ACCEPTED));
        orderService.updateOrderStatus(orderId, owner.getId(), new OrderStatusUpdateRequestDto(OrderStatus.PREPARING));
        OrderResponseDto dispatched = orderService.updateOrderStatus(
                orderId, owner.getId(), new OrderStatusUpdateRequestDto(OrderStatus.OUT_FOR_DELIVERY));

        assertEquals(OrderStatus.OUT_FOR_DELIVERY, dispatched.status());
        assertEquals("TRK-TEST1234", dispatched.deliveryTrackingId());
        verify(deliveryPort, times(1)).dispatch(eq(orderId), eq(openStore.getAddress()), eq("Συγγρού 120"));

        assertThrows(BusinessRuleException.class,
                () -> orderService.cancelOrderByCustomer(orderId, customer.getId()));
        assertThrows(BusinessRuleException.class,
                () -> orderService.updateOrderStatus(orderId, owner.getId(), new OrderStatusUpdateRequestDto(OrderStatus.REJECTED)));
        assertThrows(BusinessRuleException.class,
                () -> orderService.updateOrderStatus(orderId, owner.getId(), new OrderStatusUpdateRequestDto(OrderStatus.PREPARING)));

        OrderResponseDto completed = orderService.updateOrderStatus(
                orderId, owner.getId(), new OrderStatusUpdateRequestDto(OrderStatus.COMPLETED));
        assertEquals(OrderStatus.COMPLETED, completed.status());
    }

    @Test
    @DisplayName("Έλεγχος προϊόντος από διαφορετικό κατάστημα απορρίπτεται")
    void createOrder_ProductFromDifferentStore_ThrowsBusinessRuleException() {
        Store otherStore = createStore(owner, "Other Pizza", true, new BigDecimal("5.00"));
        Product pizza = createProduct(otherStore, "Margherita", new BigDecimal("10.00"), true);

        OrderRequestDto request = new OrderRequestDto(
                openStore.getId(),
                DeliveryType.PICKUP,
                null,
                List.of(new OrderItemRequestDto(pizza.getId(), 1))
        );

        assertThrows(BusinessRuleException.class,
                () -> orderService.createOrder(customer.getId(), request));

        assertEquals(0, orderRepository.count());
        assertEquals(0L, countOrderItems());
    }

    @Test
    @DisplayName("Έλεγχοι ρόλων και ιδιοκτησίας (UnauthorizedActionException)")
    void authorizationChecks_RejectUnauthorizedUsers() {
        OrderRequestDto request = new OrderRequestDto(
                openStore.getId(),
                DeliveryType.PICKUP,
                null,
                List.of(new OrderItemRequestDto(availableBurger.getId(), 2))
        );
        assertThrows(UnauthorizedActionException.class,
                () -> orderService.createOrder(owner.getId(), request));

        Long orderId = orderService.createOrder(customer.getId(), request).id();

        User otherCustomer = createUser("other.customer@test.gr", "Άλλος Πελάτης", Role.CUSTOMER, null);
        User otherOwner = createUser("other.owner@test.gr", "Άλλος Ιδιοκτήτης", Role.OWNER, null);

        assertThrows(UnauthorizedActionException.class,
                () -> orderService.getOrderById(orderId, otherCustomer.getId()));
        assertThrows(UnauthorizedActionException.class,
                () -> orderService.cancelOrderByCustomer(orderId, otherCustomer.getId()));
        assertThrows(UnauthorizedActionException.class,
                () -> orderService.updateOrderStatus(orderId, otherOwner.getId(),
                        new OrderStatusUpdateRequestDto(OrderStatus.ACCEPTED)));
    }

    @Test
    @DisplayName("Αστοχία POST /dispatch (timeout): Μετάβαση σε PENDING_DISPATCH_CONFIRMATION χωρίς απόκρυψη αβεβαιότητας")
    void updateOrderStatus_WhenDispatchTimesOut_TransitionsToPendingDispatchConfirmation() {
        OrderRequestDto request = new OrderRequestDto(
                openStore.getId(),
                DeliveryType.DELIVERY,
                "Συγγρού 120",
                List.of(new OrderItemRequestDto(availableBurger.getId(), 2))
        );
        Long orderId = orderService.createOrder(customer.getId(), request).id();
        orderService.updateOrderStatus(orderId, owner.getId(), new OrderStatusUpdateRequestDto(OrderStatus.ACCEPTED));

        when(deliveryPort.dispatch(eq(orderId), anyString(), anyString()))
                .thenThrow(new ExternalServiceException(
                        "Timeout από την εξωτερική υπηρεσία διανομής",
                        FailureType.TIMEOUT,
                        true
                ));

        OrderResponseDto result = orderService.updateOrderStatus(
                orderId, owner.getId(), new OrderStatusUpdateRequestDto(OrderStatus.OUT_FOR_DELIVERY));

        assertEquals(OrderStatus.PENDING_DISPATCH_CONFIRMATION, result.status());
        assertNull(result.deliveryTrackingId());
        assertNotNull(result.deliveryStatusNote());

        OrderResponseDto reloaded = orderService.getOrderById(orderId, customer.getId());
        assertEquals(OrderStatus.PENDING_DISPATCH_CONFIRMATION, reloaded.status());
    }

    @Test
    @DisplayName("Αστοχία GET /estimate: Γίνεται rollback και δεν αποθηκεύεται παραγγελία ή order_items")
    void createOrder_WhenExternalEstimateFails_RollsBackOrderAndItems() {
        when(deliveryPort.estimate(anyLong(), anyString()))
                .thenThrow(new ExternalServiceException(
                        "Η εξωτερική υπηρεσία παράδοσης δεν είναι διαθέσιμη",
                        FailureType.UNAVAILABLE,
                        false
                ));

        OrderRequestDto request = new OrderRequestDto(
                openStore.getId(),
                DeliveryType.DELIVERY,
                "Συγγρού 120",
                List.of(new OrderItemRequestDto(availableBurger.getId(), 2))
        );

        assertThrows(ExternalServiceException.class,
                () -> orderService.createOrder(customer.getId(), request));

        assertEquals(0, orderRepository.count());
        assertEquals(0L, countOrderItems());
    }

    @Test
    @DisplayName("Απόρριψη 409 (έλλειψη διανομέα): Η παραγγελία παραμένει PREPARING και δεν περνάει σε OUT_FOR_DELIVERY")
    void updateOrderStatus_WhenNoCourierAvailable_KeepsOrderInPreparing() {
        OrderRequestDto request = new OrderRequestDto(
                openStore.getId(),
                DeliveryType.DELIVERY,
                "Συγγρού 120",
                List.of(new OrderItemRequestDto(availableBurger.getId(), 2))
        );
        Long orderId = orderService.createOrder(customer.getId(), request).id();
        orderService.updateOrderStatus(orderId, owner.getId(), new OrderStatusUpdateRequestDto(OrderStatus.ACCEPTED));
        orderService.updateOrderStatus(orderId, owner.getId(), new OrderStatusUpdateRequestDto(OrderStatus.PREPARING));

        when(deliveryPort.dispatch(eq(orderId), anyString(), anyString()))
                .thenThrow(new BusinessRuleException("Δεν υπάρχουν διαθέσιμοι διανομείς"));

        assertThrows(BusinessRuleException.class,
                () -> orderService.updateOrderStatus(orderId, owner.getId(),
                        new OrderStatusUpdateRequestDto(OrderStatus.OUT_FOR_DELIVERY)));

        OrderResponseDto reloaded = orderService.getOrderById(orderId, owner.getId());
        assertEquals(OrderStatus.PREPARING, reloaded.status());
        assertNull(reloaded.deliveryTrackingId());
    }

    @Test
    @DisplayName("Reconciliation: Αν βρεθεί ανάθεση στο εξωτερικό σύστημα, η παραγγελία περνάει σε OUT_FOR_DELIVERY με trackingId")
    void reconcilePendingDispatch_WhenFoundExternally_MovesToOutForDeliveryWithTrackingId() {
        Long orderId = createPendingDispatchOrder();

        when(deliveryPort.findDispatchByOrderId(orderId))
                .thenReturn(Optional.of(new DispatchResult(
                        "TRK-RECOVERED", orderId, "ASSIGNED", "2026-12-29T10:00:00Z")));

        OrderResponseDto reconciled = orderService.reconcilePendingDispatch(orderId, owner.getId());

        assertEquals(OrderStatus.OUT_FOR_DELIVERY, reconciled.status());
        assertEquals("TRK-RECOVERED", reconciled.deliveryTrackingId());
        assertNotNull(reconciled.deliveryStatusNote());
    }

    @Test
    @DisplayName("Reconciliation: Αν ΔΕΝ βρεθεί ανάθεση (404), η παραγγελία επιστρέφει με ασφάλεια σε PREPARING")
    void reconcilePendingDispatch_WhenNotFoundExternally_ReturnsToPreparingForSafeRetry() {
        Long orderId = createPendingDispatchOrder();

        when(deliveryPort.findDispatchByOrderId(orderId)).thenReturn(Optional.empty());

        OrderResponseDto reconciled = orderService.reconcilePendingDispatch(orderId, owner.getId());

        assertEquals(OrderStatus.PREPARING, reconciled.status());
        assertNull(reconciled.deliveryTrackingId());
        assertNotNull(reconciled.deliveryStatusNote());
    }

    @Test
    @DisplayName("Health Check: Επιστρέφει UP όταν βάση & delivery είναι ενεργά και DEGRADED όταν το delivery είναι εκτός")
    void healthCheck_ReturnsUpWhenHealthy_AndDegradedWhenDeliveryDown() {
        when(deliveryPort.isHealthy()).thenReturn(true);
        var upResponse = healthController.health();
        assertEquals(HttpStatus.OK, upResponse.getStatusCode());
        assertNotNull(upResponse.getBody());
        assertEquals("UP", upResponse.getBody().get("status"));
        assertEquals("UP", upResponse.getBody().get("database"));
        assertEquals("UP", upResponse.getBody().get("externalDelivery"));

        when(deliveryPort.isHealthy()).thenReturn(false);
        var degradedResponse = healthController.health();
        assertEquals(HttpStatus.OK, degradedResponse.getStatusCode());
        assertNotNull(degradedResponse.getBody());
        assertEquals("DEGRADED", degradedResponse.getBody().get("status"));
        assertEquals("UP", degradedResponse.getBody().get("database"));
        assertEquals("DOWN", degradedResponse.getBody().get("externalDelivery"));
    }

    private Long createPendingDispatchOrder() {
        OrderRequestDto request = new OrderRequestDto(
                openStore.getId(),
                DeliveryType.DELIVERY,
                "Συγγρού 120",
                List.of(new OrderItemRequestDto(availableBurger.getId(), 2))
        );
        Long orderId = orderService.createOrder(customer.getId(), request).id();
        orderService.updateOrderStatus(orderId, owner.getId(), new OrderStatusUpdateRequestDto(OrderStatus.ACCEPTED));

        when(deliveryPort.dispatch(eq(orderId), anyString(), anyString()))
                .thenThrow(new ExternalServiceException(
                        "Timeout από την εξωτερική υπηρεσία διανομής",
                        FailureType.TIMEOUT,
                        true
                ));

        OrderResponseDto pending = orderService.updateOrderStatus(
                orderId, owner.getId(), new OrderStatusUpdateRequestDto(OrderStatus.OUT_FOR_DELIVERY));
        assertEquals(OrderStatus.PENDING_DISPATCH_CONFIRMATION, pending.status());
        return orderId;
    }

    private long countOrderItems() {
        return entityManager.createQuery("SELECT COUNT(oi) FROM OrderItem oi", Long.class)
                .getSingleResult();
    }

    private User createUser(String email, String fullName, Role role, String defaultAddress) {
        User user = new User();
        user.setEmail(email);
        user.setPasswordHash("hashed-test-password");
        user.setFullName(fullName);
        user.setRole(role);
        user.setDefaultAddress(defaultAddress);
        return userRepository.save(user);
    }

    private Store createStore(User storeOwner, String name, boolean open, BigDecimal minOrderAmount) {
        Store store = new Store();
        store.setOwner(storeOwner);
        store.setName(name);
        store.setAddress("Ελευθερίου Βενιζέλου 10");
        store.setPhone("2101234567");
        store.setArea("Καλλιθέα");
        store.setCuisineType("Burger");
        store.setOpen(open);
        store.setMinOrderAmount(minOrderAmount);
        return storeRepository.save(store);
    }

    private Product createProduct(Store store, String name, BigDecimal price, boolean available) {
        Product product = new Product();
        product.setStore(store);
        product.setName(name);
        product.setDescription("Περιγραφή δοκιμής");
        product.setPrice(price);
        product.setAvailable(available);
        return productRepository.save(product);
    }
}