package gr.hua.dit.streetfoodgo.security;

import gr.hua.dit.streetfoodgo.models.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.function.Function;

// Service που αναλαμβάνει τη δημιουργία, ανάγνωση και επικύρωση των JWT tokens
@Service
public class JwtService {

    // Το μυστικό κλειδί και ο χρόνος λήξης διαβάζονται από το application.properties / env vars
    @Value("${jwt.secret}")
    private String secretKey;

    @Value("${jwt.expiration}")
    private long jwtExpiration;

    // Μετατρέπει το string κλειδί σε κρυπτογραφικό SecretKey (HMAC-SHA256)
    private SecretKey getSignInKey() {
        return Keys.hmacShaKeyFor(secretKey.getBytes(StandardCharsets.UTF_8));
    }

    // Δημιουργεί ένα νέο JWT token για τον χρήστη με email (subject) και ρόλο (claim)
    public String generateToken(User user) {
        return Jwts.builder()
                .subject(user.getEmail())
                .claim("role", user.getRole().name())
                .issuedAt(new Date(System.currentTimeMillis()))
                .expiration(new Date(System.currentTimeMillis() + jwtExpiration))
                .signWith(getSignInKey())
                .compact();
    }

    // Επιστρέφει το email (subject) από το token
    public String extractUsername(String token) {
        return extractClaim(token, Claims::getSubject);
    }

    // Επιστρέφει τον ρόλο του χρήστη από το token
    public String extractRole(String token) {
        return extractClaim(token, claims -> claims.get("role", String.class));
    }

    // Ελέγχει αν το token είναι έγκυρο (δεν έχει λήξει)
    public boolean isTokenValid(String token, String email) {
        final String username = extractUsername(token);
        return (username.equals(email)) && !isTokenExpired(token);
    }

    private boolean isTokenExpired(String token) {
        return extractClaim(token, Claims::getExpiration).before(new Date());
    }

    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        final Claims claims = Jwts.parser()
                .verifyWith(getSignInKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
        return claimsResolver.apply(claims);
    }
}