package gr.hua.dit.streetfoodgo.services;

import gr.hua.dit.streetfoodgo.dtos.StoreRequestDto;
import gr.hua.dit.streetfoodgo.dtos.StoreResponseDto;
import gr.hua.dit.streetfoodgo.exceptions.ResourceNotFoundException;
import gr.hua.dit.streetfoodgo.exceptions.UnauthorizedActionException;
import gr.hua.dit.streetfoodgo.mappers.StreetFoodMapper;
import gr.hua.dit.streetfoodgo.models.Role;
import gr.hua.dit.streetfoodgo.models.Store;
import gr.hua.dit.streetfoodgo.models.User;
import gr.hua.dit.streetfoodgo.repositories.StoreRepository;
import gr.hua.dit.streetfoodgo.repositories.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class StoreService {

    private final StoreRepository storeRepository;
    private final UserRepository userRepository;
    private final StreetFoodMapper mapper;

    public StoreService(StoreRepository storeRepository,
                        UserRepository userRepository,
                        StreetFoodMapper mapper) {
        this.storeRepository = storeRepository;
        this.userRepository = userRepository;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<StoreResponseDto> getAllStores(String area, String cuisineType) {
        boolean hasArea = area != null && !area.isBlank();
        boolean hasCuisine = cuisineType != null && !cuisineType.isBlank();

        List<Store> stores;
        if (hasArea && hasCuisine) {
            stores = storeRepository.findByAreaIgnoreCaseAndCuisineTypeIgnoreCase(
                    area.trim(), cuisineType.trim());
        } else if (hasArea) {
            stores = storeRepository.findByAreaIgnoreCase(area.trim());
        } else if (hasCuisine) {
            stores = storeRepository.findByCuisineTypeIgnoreCase(cuisineType.trim());
        } else {
            stores = storeRepository.findAll();
        }

        return stores.stream()
                .map(mapper::toStoreResponseDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public StoreResponseDto getStoreById(Long storeId) {
        Store store = storeRepository.findById(storeId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Το κατάστημα με ID " + storeId + " δεν βρέθηκε"));
        return mapper.toStoreResponseDto(store);
    }

    @Transactional(readOnly = true)
    public List<StoreResponseDto> getStoresByOwner(Long ownerId) {
        if (!userRepository.existsById(ownerId)) {
            throw new ResourceNotFoundException("Ο χρήστης με ID " + ownerId + " δεν βρέθηκε");
        }
        return storeRepository.findByOwnerId(ownerId).stream()
                .map(mapper::toStoreResponseDto)
                .toList();
    }

    @Transactional
    public StoreResponseDto createStore(Long ownerId, StoreRequestDto request) {
        User owner = userRepository.findById(ownerId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Ο χρήστης με ID " + ownerId + " δεν βρέθηκε"));

        if (owner.getRole() != Role.OWNER) {
            throw new UnauthorizedActionException(
                    "Μόνο οι ιδιοκτήτες μπορούν να δημιουργήσουν κατάστημα");
        }

        Store store = new Store();
        store.setOwner(owner);
        store.setName(request.name().trim());
        store.setAddress(request.address().trim());
        store.setPhone(request.phone() != null ? request.phone().trim() : null);
        store.setArea(request.area().trim());
        store.setCuisineType(request.cuisineType().trim());
        store.setOpen(request.open());
        store.setMinOrderAmount(request.minOrderAmount());

        Store saved = storeRepository.save(store);
        return mapper.toStoreResponseDto(saved);
    }

    @Transactional
    public StoreResponseDto updateStore(Long storeId, Long ownerId, StoreRequestDto request) {
        Store store = storeRepository.findById(storeId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Το κατάστημα με ID " + storeId + " δεν βρέθηκε"));

        if (!store.getOwner().getId().equals(ownerId)) {
            throw new UnauthorizedActionException(
                    "Δεν έχετε δικαίωμα να τροποποιήσετε αυτό το κατάστημα");
        }

        store.setName(request.name().trim());
        store.setAddress(request.address().trim());
        store.setPhone(request.phone() != null ? request.phone().trim() : null);
        store.setArea(request.area().trim());
        store.setCuisineType(request.cuisineType().trim());
        store.setOpen(request.open());
        store.setMinOrderAmount(request.minOrderAmount());

        Store updated = storeRepository.save(store);
        return mapper.toStoreResponseDto(updated);
    }

    @Transactional
    public StoreResponseDto updateStoreOpenStatus(Long storeId, Long ownerId, boolean open) {
        Store store = storeRepository.findById(storeId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Το κατάστημα με ID " + storeId + " δεν βρέθηκε"));

        if (!store.getOwner().getId().equals(ownerId)) {
            throw new UnauthorizedActionException(
                    "Δεν έχετε δικαίωμα να αλλάξετε την κατάσταση αυτού του καταστήματος");
        }

        store.setOpen(open);
        Store updated = storeRepository.save(store);
        return mapper.toStoreResponseDto(updated);
    }
}