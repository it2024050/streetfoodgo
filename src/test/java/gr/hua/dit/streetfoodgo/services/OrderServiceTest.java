package gr.hua.dit.streetfoodgo.services;

import gr.hua.dit.streetfoodgo.dtos.OrderItemRequestDto;
import gr.hua.dit.streetfoodgo.dtos.OrderRequestDto;
import gr.hua.dit.streetfoodgo.dtos.OrderResponseDto;
import gr.hua.dit.streetfoodgo.dtos.OrderStatusUpdateRequestDto;
import gr.hua.dit.streetfoodgo.exceptions.BusinessRuleException;
import gr.hua.dit.streetfoodgo.exceptions.UnauthorizedActionException;
import gr.hua.dit.streetfoodgo.models.DeliveryType;
import gr.hua.dit.streetfoodgo.models.OrderStatus;
import gr.hua.dit.streetfoodgo.models.Product;
import gr.hua.dit.streetfoodgo.models.Role;
import gr.hua.dit.streetfoodgo.models.Store;
import gr.hua.dit.streetfoodgo.models.User;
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

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class OrderServiceTest {

    @Autowired
    private OrderService orderService;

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

    private User owner;
    private User customer;
    private Store openStore;
    private Product availableBurger;
    private Product unavailableFries;

    @BeforeEach
    void setUp() {
        // Καθαρισμός με σειρά που σέβεται τα foreign keys (χωρίς @Transactional στο test class
        // ώστε να ελέγχεται η πραγματική συμπεριφορά commit/rollback του OrderService)
        orderRepository.deleteAll();
        productRepository.deleteAll();
        storeRepository.deleteAll();
        userRepository.deleteAll();

        owner = createUser("owner@test.gr", "Ιδιοκτήτης Test", Role.OWNER, null);
        customer = createUser("customer@test.gr", "Πελάτης Test", Role.CUSTOMER, "Θησέως 50, Καλλιθέα");

        openStore = createStore(owner, "Street Burger", true, new BigDecimal("10.00"));
        availableBurger = createProduct(openStore, "Classic Burger", new BigDecimal("5.00"), true);
        unavailableFries = createProduct(openStore, "Special Fries", new BigDecimal("3.50"), false);
    }

    @Test
    @DisplayName("Κανόνας 5: Έγκυρη παραγγελία Delivery αποθηκεύεται και κλειδώνει την τιμή")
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
        assertEquals(0, new BigDecimal("10.00").compareTo(created.totalAmount()));
        assertEquals(1, created.items().size());
        assertEquals(0, new BigDecimal("5.00").compareTo(created.items().get(0).unitPrice()));

        // Αλλάζουμε εκ των υστέρων την τιμή του προϊόντος στον κατάλογο
        availableBurger.setPrice(new BigDecimal("9.00"));
        productRepository.save(availableBurger);

        // Η παλιά παραγγελία πρέπει να διατηρεί την κλειδωμένη τιμή (5.00€ x 2 = 10.00€)
        OrderResponseDto reloaded = orderService.getOrderById(created.id(), customer.getId());
        assertEquals(0, new BigDecimal("5.00").compareTo(reloaded.items().get(0).unitPrice()));
        assertEquals(0, new BigDecimal("10.00").compareTo(reloaded.items().get(0).subtotal()));
        assertEquals(0, new BigDecimal("10.00").compareTo(reloaded.totalAmount()));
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
                List.of(new OrderItemRequestDto(availableBurger.getId(), 1)) // 5.00€ < 10.00€
        );

        assertThrows(BusinessRuleException.class,
                () -> orderService.createOrder(customer.getId(), request));

        assertEquals(0, orderRepository.count());
        assertEquals(0L, countOrderItems());
    }

    @Test
    @DisplayName("Κανόνας 2: Παραγγελία Pickup κάτω από το ελάχιστο ποσό επιτρέπεται")
    void createOrder_PickupBelowMinimumAmount_Succeeds() {
        OrderRequestDto request = new OrderRequestDto(
                openStore.getId(),
                DeliveryType.PICKUP,
                null,
                List.of(new OrderItemRequestDto(availableBurger.getId(), 1)) // 5.00€
        );

        OrderResponseDto created = orderService.createOrder(customer.getId(), request);

        assertEquals(DeliveryType.PICKUP, created.deliveryType());
        assertNull(created.deliveryAddress());
        assertEquals(0, new BigDecimal("5.00").compareTo(created.totalAmount()));
        assertEquals(1, orderRepository.count());
        assertEquals(1L, countOrderItems());
    }

    @Test
    @DisplayName("Κανόνας 4 & @Transactional: Αν ένα προϊόν είναι μη διαθέσιμο δεν μένει καμία εγγραφή")
    void createOrder_WhenSecondItemUnavailable_SavesNoOrderOrItems() {
        OrderRequestDto request = new OrderRequestDto(
                openStore.getId(),
                DeliveryType.DELIVERY,
                "Συγγρού 120",
                List.of(
                        new OrderItemRequestDto(availableBurger.getId(), 2), // διαθέσιμο (10.00€)
                        new OrderItemRequestDto(unavailableFries.getId(), 1) // μη διαθέσιμο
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
    @DisplayName("Κανόνας 3: Σε OUT_FOR_DELIVERY απαγορεύεται ακύρωση/απόρριψη, επιτρέπεται μόνο COMPLETED")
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
        orderService.updateOrderStatus(orderId, owner.getId(), new OrderStatusUpdateRequestDto(OrderStatus.OUT_FOR_DELIVERY));

        // Ο πελάτης δεν μπορεί να ακυρώσει
        assertThrows(BusinessRuleException.class,
                () -> orderService.cancelOrderByCustomer(orderId, customer.getId()));

        // Ο ιδιοκτήτης δεν μπορεί να απορρίψει ή να γυρίσει πίσω σε PREPARING
        assertThrows(BusinessRuleException.class,
                () -> orderService.updateOrderStatus(orderId, owner.getId(), new OrderStatusUpdateRequestDto(OrderStatus.REJECTED)));
        assertThrows(BusinessRuleException.class,
                () -> orderService.updateOrderStatus(orderId, owner.getId(), new OrderStatusUpdateRequestDto(OrderStatus.PREPARING)));

        // Επιτρέπεται μόνο η ολοκλήρωση (COMPLETED)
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
        // OWNER δεν μπορεί να υποβάλει παραγγελία ως πελάτης
        OrderRequestDto request = new OrderRequestDto(
                openStore.getId(),
                DeliveryType.PICKUP,
                null,
                List.of(new OrderItemRequestDto(availableBurger.getId(), 2))
        );
        assertThrows(UnauthorizedActionException.class,
                () -> orderService.createOrder(owner.getId(), request));

        // Δημιουργούμε έγκυρη παραγγελία από τον customer
        Long orderId = orderService.createOrder(customer.getId(), request).id();

        User otherCustomer = createUser("other.customer@test.gr", "Άλλος Πελάτης", Role.CUSTOMER, null);
        User otherOwner = createUser("other.owner@test.gr", "Άλλος Ιδιοκτήτης", Role.OWNER, null);

        // Άλλος πελάτης δεν μπορεί να δει ή να ακυρώσει ξένη παραγγελία
        assertThrows(UnauthorizedActionException.class,
                () -> orderService.getOrderById(orderId, otherCustomer.getId()));
        assertThrows(UnauthorizedActionException.class,
                () -> orderService.cancelOrderByCustomer(orderId, otherCustomer.getId()));

        // Άλλος ιδιοκτήτης δεν μπορεί να αλλάξει κατάσταση σε ξένη παραγγελία
        assertThrows(UnauthorizedActionException.class,
                () -> orderService.updateOrderStatus(orderId, otherOwner.getId(),
                        new OrderStatusUpdateRequestDto(OrderStatus.ACCEPTED)));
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