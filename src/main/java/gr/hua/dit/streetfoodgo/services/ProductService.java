package gr.hua.dit.streetfoodgo.services;

import gr.hua.dit.streetfoodgo.dtos.ProductRequestDto;
import gr.hua.dit.streetfoodgo.dtos.ProductResponseDto;
import gr.hua.dit.streetfoodgo.exceptions.BusinessRuleException;
import gr.hua.dit.streetfoodgo.exceptions.ResourceNotFoundException;
import gr.hua.dit.streetfoodgo.exceptions.UnauthorizedActionException;
import gr.hua.dit.streetfoodgo.mappers.StreetFoodMapper;
import gr.hua.dit.streetfoodgo.models.Product;
import gr.hua.dit.streetfoodgo.models.Store;
import gr.hua.dit.streetfoodgo.repositories.ProductRepository;
import gr.hua.dit.streetfoodgo.repositories.StoreRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

@Service
public class ProductService {

    private final ProductRepository productRepository;
    private final StoreRepository storeRepository;
    private final StreetFoodMapper mapper;

    public ProductService(ProductRepository productRepository,
                          StoreRepository storeRepository,
                          StreetFoodMapper mapper) {
        this.productRepository = productRepository;
        this.storeRepository = storeRepository;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<ProductResponseDto> getProductsByStore(Long storeId, boolean onlyAvailable) {
        if (!storeRepository.existsById(storeId)) {
            throw new ResourceNotFoundException("Το κατάστημα με ID " + storeId + " δεν βρέθηκε");
        }

        List<Product> products = onlyAvailable
                ? productRepository.findByStoreIdAndAvailableTrue(storeId)
                : productRepository.findByStoreId(storeId);

        return products.stream()
                .map(mapper::toProductResponseDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public ProductResponseDto getProductById(Long productId) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Το προϊόν με ID " + productId + " δεν βρέθηκε"));
        return mapper.toProductResponseDto(product);
    }

    @Transactional
    public ProductResponseDto createProduct(Long storeId, Long ownerId, ProductRequestDto request) {
        Store store = storeRepository.findById(storeId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Το κατάστημα με ID " + storeId + " δεν βρέθηκε"));

        if (!store.getOwner().getId().equals(ownerId)) {
            throw new UnauthorizedActionException(
                    "Δεν έχετε δικαίωμα να προσθέσετε προϊόν σε αυτό το κατάστημα");
        }

        validatePositivePrice(request.price());

        Product product = new Product();
        product.setStore(store);
        product.setName(request.name().trim());
        product.setDescription(request.description() != null ? request.description().trim() : null);
        product.setPrice(request.price());
        product.setAvailable(Boolean.TRUE.equals(request.available()));

        Product saved = productRepository.save(product);
        return mapper.toProductResponseDto(saved);
    }

    @Transactional
    public ProductResponseDto updateProduct(Long productId, Long ownerId, ProductRequestDto request) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Το προϊόν με ID " + productId + " δεν βρέθηκε"));

        if (!product.getStore().getOwner().getId().equals(ownerId)) {
            throw new UnauthorizedActionException(
                    "Δεν έχετε δικαίωμα να τροποποιήσετε αυτό το προϊόν");
        }

        validatePositivePrice(request.price());

        product.setName(request.name().trim());
        product.setDescription(request.description() != null ? request.description().trim() : null);
        product.setPrice(request.price());
        product.setAvailable(Boolean.TRUE.equals(request.available()));

        Product updated = productRepository.save(product);
        return mapper.toProductResponseDto(updated);
    }

    @Transactional
    public ProductResponseDto updateProductAvailability(Long productId, Long ownerId, boolean available) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Το προϊόν με ID " + productId + " δεν βρέθηκε"));

        if (!product.getStore().getOwner().getId().equals(ownerId)) {
            throw new UnauthorizedActionException(
                    "Δεν έχετε δικαίωμα να αλλάξετε τη διαθεσιμότητα αυτού του προϊόντος");
        }

        product.setAvailable(available);
        Product updated = productRepository.save(product);
        return mapper.toProductResponseDto(updated);
    }

    private void validatePositivePrice(BigDecimal price) {
        if (price == null || price.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessRuleException("Η τιμή του προϊόντος πρέπει να είναι μεγαλύτερη από 0");
        }
    }
}