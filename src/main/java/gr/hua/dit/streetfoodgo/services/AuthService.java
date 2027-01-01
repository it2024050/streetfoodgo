package gr.hua.dit.streetfoodgo.services;

import gr.hua.dit.streetfoodgo.models.Role;
import gr.hua.dit.streetfoodgo.models.User;
import gr.hua.dit.streetfoodgo.repositories.UserRepository;
import gr.hua.dit.streetfoodgo.security.JwtService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Map;

// Ενδιάμεσο Service (Controller -> Service -> Repository) για την εγγραφή και σύνδεση χρηστών
@Service
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthService(UserRepository userRepository,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    public Map<String, Object> register(String fullName, String email, String password,
                                        String roleStr, String defaultAddress) {
        // Validation για κενά υποχρεωτικά πεδία
        if (fullName == null || fullName.isBlank() ||
                email == null || email.isBlank() ||
                password == null || password.isBlank()) {
            throw new IllegalArgumentException("Συμπλήρωσε όλα τα υποχρεωτικά πεδία (fullName, email, password).");
        }

        String normalizedEmail = email.trim().toLowerCase();

        if (userRepository.findByEmail(normalizedEmail).isPresent()) {
            throw new IllegalArgumentException("Υπάρχει ήδη χρήστης με αυτό το email.");
        }

        Role role = Role.CUSTOMER;
        if (roleStr != null && !roleStr.isBlank()) {
            try {
                role = Role.valueOf(roleStr.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Μη έγκυρος ρόλος χρήστη.");
            }
        }

        User user = new User();
        user.setFullName(fullName.trim());
        user.setEmail(normalizedEmail);
        // Κρυπτογράφηση κωδικού με BCrypt πριν την αποθήκευση στη βάση
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setRole(role);
        user.setDefaultAddress(defaultAddress);

        userRepository.save(user);

        String token = jwtService.generateToken(user);
        return Map.of(
                "message", "Η εγγραφή ολοκληρώθηκε!",
                "token", token,
                "fullName", user.getFullName(),
                "role", user.getRole().name()
        );
    }

    public Map<String, Object> login(String email, String password) {
        // Validation για κενά πεδία
        if (email == null || email.isBlank() ||
                password == null || password.isBlank()) {
            throw new IllegalArgumentException("Συμπλήρωσε email και κωδικό.");
        }

        User user = userRepository.findByEmail(email.trim().toLowerCase())
                .orElseThrow(() -> new IllegalArgumentException("Λάθος email ή κωδικός."));

        // Σύγκριση απλού κωδικού με το BCrypt hash της βάσης
        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new IllegalArgumentException("Λάθος email ή κωδικός.");
        }

        String token = jwtService.generateToken(user);
        return Map.of(
                "token", token,
                "fullName", user.getFullName(),
                "role", user.getRole().name()
        );
    }
}