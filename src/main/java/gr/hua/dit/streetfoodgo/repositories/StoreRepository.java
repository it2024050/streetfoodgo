package gr.hua.dit.streetfoodgo.repositories;

import gr.hua.dit.streetfoodgo.models.Store;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface StoreRepository extends JpaRepository<Store, Long> {
    List<Store> findByAreaIgnoreCase(String area);
    List<Store> findByCuisineTypeIgnoreCase(String cuisineType);
    List<Store> findByAreaIgnoreCaseAndCuisineTypeIgnoreCase(String area, String cuisineType);
    List<Store> findByOwnerId(Long ownerId);
}