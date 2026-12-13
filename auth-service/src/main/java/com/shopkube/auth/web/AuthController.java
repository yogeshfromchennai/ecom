package com.shopkube.auth.web;

import com.shopkube.auth.token.IssuedToken;
import com.shopkube.auth.token.TokenService;
import com.shopkube.auth.user.Credentials;
import com.shopkube.auth.user.UserService;
import com.shopkube.auth.user.UserView;
import java.time.Instant;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The three endpoints of api.md. Errors are mapped by {@link ApiExceptionHandler}. */
@RestController
@RequestMapping("/auth")
public class AuthController {

    /** {@code toString} hides the token, because Spring logs response objects at DEBUG (BR-5). */
    record LoginResponse(String token, Instant expiresAt, List<String> roles) {
        @Override
        public String toString() {
            return "LoginResponse[token=<redacted>, expiresAt=" + expiresAt + ", roles=" + roles + "]";
        }
    }

    private final UserService users;
    private final TokenService tokens;

    public AuthController(UserService users, TokenService tokens) {
        this.users = users;
        this.tokens = tokens;
    }

    @PostMapping(path = "/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<UserView> register(@RequestBody Credentials credentials) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(users.register(credentials));
    }

    @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<LoginResponse> login(@RequestBody Credentials credentials) {
        // A missing field is a bad request, not a failed login, which is all UserService could make of it.
        if (credentials.username() == null || credentials.password() == null) {
            throw new ApiExceptionHandler.InvalidRequestException();
        }
        IssuedToken issued = tokens.issue(users.login(credentials));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new LoginResponse(issued.token(), issued.expiresAt(), issued.roles()));
    }

    /** Identity comes from the verified token only: no store call and no request parameter (no IDOR). */
    @GetMapping("/me")
    UserView me(@AuthenticationPrincipal Jwt jwt) {
        return new UserView(jwt.getSubject(), jwt.getClaimAsStringList("roles"));
    }
}
