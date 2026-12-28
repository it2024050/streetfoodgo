package gr.hua.dit.streetfoodgo.controllers;

import gr.hua.dit.streetfoodgo.models.Role;
import gr.hua.dit.streetfoodgo.models.User;
import gr.hua.dit.streetfoodgo.repositories.UserRepository;
import gr.hua.dit.streetfoodgo.security.JwtService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthController(UserRepository userRepository,
                          PasswordEncoder passwordEncoder,
                          JwtService jwtService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody RegisterRequest request) {
        if (userRepository.existsByEmail(request.email())) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "Υπάρχει ήδη χρήστης με αυτό το email."));
        }

        Role role = (request.role() != null && request.role().equalsIgnoreCase("OWNER"))
                ? Role.OWNER
                : Role.CUSTOMER;

        User user = new User();
        user.setFullName(request.fullName());
        user.setEmail(request.email());
        user.setPasswordHash(passwordEncoder.encode(request.password())); // Κρυπτογράφηση με BCrypt
        user.setRole(role);
        user.setDefaultAddress(request.defaultAddress());

        userRepository.save(user);

        String token = jwtService.generateToken(user.getEmail(), user.getRole().name());

        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "message", "Η εγγραφή ολοκληρώθηκε!",
                "token", token,
                "fullName", user.getFullName(),
                "role", user.getRole().name()
        ));
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest request) {
        Optional<User> optionalUser = userRepository.findByEmail(request.email());

        if (optionalUser.isEmpty() || !passwordEncoder.matches(request.password(), optionalUser.get().getPasswordHash())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "Λάθος email ή κωδικός."));
        }

        User user = optionalUser.get();
        String token = jwtService.generateToken(user.getEmail(), user.getRole().name());

        return ResponseEntity.ok(Map.of(
                "token", token,
                "fullName", user.getFullName(),
                "role", user.getRole().name()
        ));
    }

    // DTO records για τα JSON αιτήματα
    public record RegisterRequest(String fullName, String email, String password, String role, String defaultAddress) {}
    public record LoginRequest(String email, String password) {}
}