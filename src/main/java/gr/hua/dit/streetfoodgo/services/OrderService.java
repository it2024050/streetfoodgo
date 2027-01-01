package gr.hua.dit.streetfoodgo.services;

import gr.hua.dit.streetfoodgo.dtos.OrderItemRequestDto;
import gr.hua.dit.streetfoodgo.dtos.OrderRequestDto;
import gr.hua.dit.streetfoodgo.dtos.OrderResponseDto;
import gr.hua.dit.streetfoodgo.dtos.OrderStatusUpdateRequestDto;
import gr.hua.dit.streetfoodgo.exceptions.BusinessRuleException;
import gr.hua.dit.streetfoodgo.exceptions.ExternalServiceException;
import gr.hua.dit.streetfoodgo.exceptions.ResourceNotFoundException;
import gr.hua.dit.streetfoodgo.exceptions.UnauthorizedActionException;
import gr.hua.dit.streetfoodgo.mappers.StreetFoodMapper;
import gr.hua.dit.streetfoodgo.models.DeliveryType;
import gr.hua.dit.streetfoodgo.models.Order;
import gr.hua.dit.streetfoodgo.models.OrderItem;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

@Service
public class OrderService {

    private final OrderRepository orderRepository;
    private final StoreRepository storeRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final StreetFoodMapper mapper;
    private final DeliveryPort deliveryPort;

    public OrderService(OrderRepository orderRepository,
                        StoreRepository storeRepository,
                        ProductRepository productRepository,
                        UserRepository userRepository,
                        StreetFoodMapper mapper,
                        DeliveryPort deliveryPort) {
        this.orderRepository = orderRepository;
        this.storeRepository = storeRepository;
        this.productRepository = productRepository;
        this.userRepository = userRepository;
        this.mapper = mapper;
        this.deliveryPort = deliveryPort;
    }

    @Transactional
    public OrderResponseDto createOrder(Long customerId, OrderRequestDto request) {
        User customer = userRepository.findById(customerId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Ο χρήστης με ID " + customerId + " δεν βρέθηκε"));

        if (customer.getRole() != Role.CUSTOMER) {
            throw new UnauthorizedActionException(
                    "Μόνο οι πελάτες μπορούν να υποβάλουν παραγγελία");
        }

        Store store = storeRepository.findById(request.storeId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Το κατάστημα με ID " + request.storeId() + " δεν βρέθηκε"));

        // Κανόνας 1: Κλειστό κατάστημα -> καμία νέα παραγγελία
        if (!store.isOpen()) {
            throw new BusinessRuleException(
                    "Το κατάστημα είναι κλειστό και δεν δέχεται παραγγελίες αυτή τη στιγμή");
        }

        if (request.deliveryType() == null) {
            throw new BusinessRuleException("Ο τύπος παραλαβής/παράδοσης είναι υποχρεωτικός");
        }

        if (request.items() == null || request.items().isEmpty()) {
            throw new BusinessRuleException(
                    "Η παραγγελία πρέπει να περιέχει τουλάχιστον ένα προϊόν");
        }

        String resolvedAddress = null;
        if (request.deliveryType() == DeliveryType.DELIVERY) {
            String candidate = (request.deliveryAddress() != null && !request.deliveryAddress().isBlank())
                    ? request.deliveryAddress().trim()
                    : customer.getDefaultAddress();

            if (candidate == null || candidate.isBlank()) {
                throw new BusinessRuleException(
                        "Η διεύθυνση παράδοσης είναι υποχρεωτική για παραγγελίες DELIVERY");
            }
            resolvedAddress = candidate.trim();
        }

        Order order = new Order();
        order.setCustomer(customer);
        order.setStore(store);
        order.setDeliveryType(request.deliveryType());
        order.setDeliveryAddress(resolvedAddress);
        order.setStatus(OrderStatus.PENDING);

        BigDecimal itemsSubtotal = BigDecimal.ZERO;

        for (OrderItemRequestDto itemRequest : request.items()) {
            if (itemRequest.quantity() == null || itemRequest.quantity() < 1) {
                throw new BusinessRuleException("Η ποσότητα κάθε προϊόντος πρέπει να είναι τουλάχιστον 1");
            }

            Product product = productRepository.findById(itemRequest.productId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Το προϊόν με ID " + itemRequest.productId() + " δεν βρέθηκε"));

            if (!product.getStore().getId().equals(store.getId())) {
                throw new BusinessRuleException(
                        "Το προϊόν \"" + product.getName() + "\" δεν ανήκει σε αυτό το κατάστημα");
            }

            // Κανόνας 4: Μη διαθέσιμο προϊόν
            if (!product.isAvailable()) {
                throw new BusinessRuleException(
                        "Το προϊόν \"" + product.getName() + "\" δεν είναι διαθέσιμο αυτή τη στιγμή");
            }

            // Κανόνας 5: Κλείδωμα τιμής από τη βάση τη στιγμή της παραγγελίας
            OrderItem item = new OrderItem();
            item.setProduct(product);
            item.setQuantity(itemRequest.quantity());
            item.setUnitPrice(product.getPrice());
            order.addItem(item);

            BigDecimal lineTotal = product.getPrice()
                    .multiply(BigDecimal.valueOf(itemRequest.quantity()));
            itemsSubtotal = itemsSubtotal.add(lineTotal);
        }

        // Κανόνας 2: Ελάχιστη αξία παραγγελίας για Delivery
        if (request.deliveryType() == DeliveryType.DELIVERY
                && store.getMinOrderAmount() != null
                && itemsSubtotal.compareTo(store.getMinOrderAmount()) < 0) {
            throw new BusinessRuleException(
                    "Η ελάχιστη αξία παραγγελίας για Delivery είναι " + store.getMinOrderAmount() + "€");
        }

        BigDecimal deliveryFee = BigDecimal.ZERO;
        if (request.deliveryType() == DeliveryType.DELIVERY) {
            // Εξωτερική κλήση GET /estimate μόνο για DELIVERY
            DeliveryEstimate estimate = deliveryPort.estimate(store.getId(), resolvedAddress);
            deliveryFee = estimate.deliveryFee();
            order.setEstimatedDeliveryMinutes(estimate.etaMinutes());
        }

        order.setDeliveryFee(deliveryFee);
        order.setTotalAmount(itemsSubtotal.add(deliveryFee));

        // Το CascadeType.ALL στο Order.items αποθηκεύει μαζί Order και OrderItems στην ίδια συναλλαγή
        Order savedOrder = orderRepository.save(order);
        return mapper.toOrderResponseDto(savedOrder);
    }

    @Transactional(readOnly = true)
    public OrderResponseDto getOrderById(Long orderId, Long requesterId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Η παραγγελία με ID " + orderId + " δεν βρέθηκε"));

        boolean isCustomer = order.getCustomer().getId().equals(requesterId);
        boolean isStoreOwner = order.getStore().getOwner().getId().equals(requesterId);

        if (!isCustomer && !isStoreOwner) {
            throw new UnauthorizedActionException(
                    "Δεν έχετε δικαίωμα προβολής αυτής της παραγγελίας");
        }

        return mapper.toOrderResponseDto(order);
    }

    @Transactional(readOnly = true)
    public List<OrderResponseDto> getOrdersByCustomer(Long customerId) {
        if (!userRepository.existsById(customerId)) {
            throw new ResourceNotFoundException("Ο χρήστης με ID " + customerId + " δεν βρέθηκε");
        }

        return orderRepository.findByCustomerIdOrderByCreatedAtDesc(customerId).stream()
                .map(mapper::toOrderResponseDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<OrderResponseDto> getOrdersByStore(Long storeId, Long ownerId, OrderStatus status) {
        Store store = storeRepository.findById(storeId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Το κατάστημα με ID " + storeId + " δεν βρέθηκε"));

        if (!store.getOwner().getId().equals(ownerId)) {
            throw new UnauthorizedActionException(
                    "Δεν έχετε δικαίωμα προβολής των παραγγελιών αυτού του καταστήματος");
        }

        List<Order> orders = (status != null)
                ? orderRepository.findByStoreIdAndStatus(storeId, status)
                : orderRepository.findByStoreIdOrderByCreatedAtDesc(storeId);

        return orders.stream()
                .map(mapper::toOrderResponseDto)
                .toList();
    }

    @Transactional
    public OrderResponseDto updateOrderStatus(Long orderId,
                                              Long ownerId,
                                              OrderStatusUpdateRequestDto request) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Η παραγγελία με ID " + orderId + " δεν βρέθηκε"));

        if (!order.getStore().getOwner().getId().equals(ownerId)) {
            throw new UnauthorizedActionException(
                    "Δεν έχετε δικαίωμα να ενημερώσετε αυτή την παραγγελία");
        }

        if (request == null || request.status() == null) {
            throw new BusinessRuleException("Η νέα κατάσταση της παραγγελίας είναι υποχρεωτική");
        }

        validateStatusTransition(order.getStatus(), request.status(), order.getDeliveryType());

        // Εξωτερική κλήση POST /dispatch όταν DELIVERY παραγγελία φεύγει πρώτη φορά για παράδοση
        boolean requiresExternalDispatch = order.getDeliveryType() == DeliveryType.DELIVERY
                && request.status() == OrderStatus.OUT_FOR_DELIVERY
                && order.getStatus() != OrderStatus.PENDING_DISPATCH_CONFIRMATION
                && order.getDeliveryTrackingId() == null;

        if (requiresExternalDispatch) {
            try {
                DispatchResult dispatchResult = deliveryPort.dispatch(
                        order.getId(),
                        order.getStore().getAddress(),
                        order.getDeliveryAddress()
                );
                order.setDeliveryTrackingId(dispatchResult.trackingId());
                order.setDeliveryStatusNote("Ανατέθηκε σε διανομέα (" + dispatchResult.trackingId() + ")");
                order.setStatus(OrderStatus.OUT_FOR_DELIVERY);
            } catch (ExternalServiceException ex) {
                if (ex.isUncertainOutcome()) {
                    order.setStatus(OrderStatus.PENDING_DISPATCH_CONFIRMATION);
                    order.setDeliveryStatusNote(ex.getMessage());
                    Order pendingOrder = orderRepository.save(order);
                    return mapper.toOrderResponseDto(pendingOrder);
                }
                throw ex;
            }
        } else {
            order.setStatus(request.status());
        }

        Order updated = orderRepository.save(order);
        return mapper.toOrderResponseDto(updated);
    }

    @Transactional
    public OrderResponseDto reconcilePendingDispatch(Long orderId, Long ownerId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Η παραγγελία με ID " + orderId + " δεν βρέθηκε"));

        if (!order.getStore().getOwner().getId().equals(ownerId)) {
            throw new UnauthorizedActionException(
                    "Δεν έχετε δικαίωμα να ελέγξετε την αποστολή αυτής της παραγγελίας");
        }

        if (order.getStatus() != OrderStatus.PENDING_DISPATCH_CONFIRMATION) {
            throw new BusinessRuleException(
                    "Η παραγγελία δεν βρίσκεται σε κατάσταση αναμονής επιβεβαίωσης διανομέα");
        }

        Optional<DispatchResult> existingDispatch = deliveryPort.findDispatchByOrderId(order.getId());

        if (existingDispatch.isPresent()) {
            DispatchResult dispatch = existingDispatch.get();
            order.setDeliveryTrackingId(dispatch.trackingId());
            order.setStatus(OrderStatus.OUT_FOR_DELIVERY);
            order.setDeliveryStatusNote(
                    "Επιβεβαιώθηκε ανάθεση διανομέα (" + dispatch.trackingId() + ") μετά από έλεγχο");
        } else {
            // Επιβεβαιωμένα (404) δεν έγινε ανάθεση στο εξωτερικό σύστημα -> ασφαλής επιστροφή σε PREPARING
            order.setStatus(OrderStatus.PREPARING);
            order.setDeliveryStatusNote(
                    "Δεν βρέθηκε ανάθεση στο εξωτερικό σύστημα. Μπορείτε να προσπαθήσετε ξανά την αποστολή.");
        }

        Order updated = orderRepository.save(order);
        return mapper.toOrderResponseDto(updated);
    }

    @Transactional
    public OrderResponseDto cancelOrderByCustomer(Long orderId, Long customerId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Η παραγγελία με ID " + orderId + " δεν βρέθηκε"));

        if (!order.getCustomer().getId().equals(customerId)) {
            throw new UnauthorizedActionException(
                    "Δεν έχετε δικαίωμα να ακυρώσετε αυτή την παραγγελία");
        }

        // Κανόνας 3: Καμία ακύρωση/τροποποίηση όταν είναι σε παράδοση
        if (order.getStatus() == OrderStatus.OUT_FOR_DELIVERY) {
            throw new BusinessRuleException(
                    "Η παραγγελία είναι ήδη σε παράδοση και δεν μπορεί να ακυρωθεί");
        }

        if (order.getStatus() != OrderStatus.PENDING) {
            throw new BusinessRuleException(
                    "Η παραγγελία μπορεί να ακυρωθεί από τον πελάτη μόνο όσο εκκρεμεί (PENDING)");
        }

        order.setStatus(OrderStatus.REJECTED);
        Order updated = orderRepository.save(order);
        return mapper.toOrderResponseDto(updated);
    }

    private void validateStatusTransition(OrderStatus current,
                                          OrderStatus next,
                                          DeliveryType deliveryType) {
        if (current == next) {
            throw new BusinessRuleException("Η παραγγελία βρίσκεται ήδη στην κατάσταση " + next);
        }

        switch (current) {
            case PENDING -> {
                if (next == OrderStatus.ACCEPTED || next == OrderStatus.REJECTED) {
                    return;
                }
            }
            case ACCEPTED -> {
                if (next == OrderStatus.PREPARING || next == OrderStatus.REJECTED) {
                    return;
                }
                if (deliveryType == DeliveryType.DELIVERY
                        && (next == OrderStatus.OUT_FOR_DELIVERY
                        || next == OrderStatus.PENDING_DISPATCH_CONFIRMATION)) {
                    return;
                }
                if (deliveryType == DeliveryType.PICKUP && next == OrderStatus.COMPLETED) {
                    return;
                }
            }
            case PREPARING -> {
                if (deliveryType == DeliveryType.DELIVERY
                        && (next == OrderStatus.OUT_FOR_DELIVERY
                        || next == OrderStatus.PENDING_DISPATCH_CONFIRMATION)) {
                    return;
                }
                if (deliveryType == DeliveryType.PICKUP && next == OrderStatus.COMPLETED) {
                    return;
                }
            }
            case PENDING_DISPATCH_CONFIRMATION -> {
                if (next == OrderStatus.OUT_FOR_DELIVERY
                        || next == OrderStatus.PREPARING
                        || next == OrderStatus.REJECTED) {
                    return;
                }
            }
            case OUT_FOR_DELIVERY -> {
                if (next == OrderStatus.COMPLETED) {
                    return;
                }
                throw new BusinessRuleException(
                        "Η παραγγελία είναι ήδη σε παράδοση και δεν μπορεί να τροποποιηθεί ή να απορριφθεί");
            }
            case COMPLETED, REJECTED -> throw new BusinessRuleException(
                    "Η παραγγελία έχει ολοκληρωθεί ή απορριφθεί και δεν επιδέχεται άλλη αλλαγή");
        }

        throw new BusinessRuleException(
                "Μη επιτρεπτή μετάβαση κατάστασης από " + current + " σε " + next);
    }
}