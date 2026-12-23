package com.karishma.wallet.idempotency;

import com.karishma.wallet.error.IdempotencyKeyReusedException;
import com.karishma.wallet.error.MissingIdempotencyKeyException;
import com.karishma.wallet.error.PayloadTooLargeException;
import com.karishma.wallet.error.RequestInProgressException;
import com.karishma.wallet.idempotency.IdempotencyStore.StoredResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.RequestPath;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.util.ContentCachingResponseWrapper;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/** Requires an Idempotency-Key on the money endpoints. Runs outside the services, so their retry still works. */
@Component
public class IdempotencyFilter extends OncePerRequestFilter {

    // Same matcher as the controllers, so an encoded path cannot reach a money endpoint without a key.
    private static final List<PathPattern> MONEY_PATHS =
            List.of("/wallets/{id}/deposit", "/wallets/{id}/withdraw", "/transfers").stream()
                    .map(PathPatternParser.defaultInstance::parse).toList();

    private static final int MAX_BODY_BYTES = 16 * 1024;

    private final IdempotencyStore store;
    private final HandlerExceptionResolver exceptionResolver;

    public IdempotencyFilter(IdempotencyStore store,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        this.store = store;
        this.exceptionResolver = exceptionResolver;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!"POST".equals(request.getMethod())) {
            return true;
        }
        PathContainer path = RequestPath.parse(request.getRequestURI(), request.getContextPath())
                .pathWithinApplication();
        return MONEY_PATHS.stream().noneMatch(p -> p.matches(path));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        ContentCachingResponseWrapper buffered = new ContentCachingResponseWrapper(response);
        boolean[] ran = {false};
        StoredResponse stored;
        try {
            String key = request.getHeader("Idempotency-Key");
            if (!StringUtils.hasText(key)) {
                throw new MissingIdempotencyKeyException();
            }
            byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
            if (body.length > MAX_BODY_BYTES) {
                throw new PayloadTooLargeException(MAX_BODY_BYTES);
            }
            stored = store.execute(key, hash(request, body), () -> {
                ran[0] = true;
                return run(chain, new CachedBodyRequest(request, body), buffered);
            });
        } catch (MissingIdempotencyKeyException | PayloadTooLargeException | IdempotencyKeyReusedException
                | RequestInProgressException e) {
            // Filters run outside the controllers, so hand the error to ApiExceptionHandler explicitly.
            exceptionResolver.resolveException(request, response, null, e);
            return;
        }
        if (ran[0]) {
            buffered.copyBodyToResponse(); // only after the result is stored
            return;
        }
        response.setStatus(stored.status());
        // every error body in this API is a ProblemDetail
        response.setContentType(stored.status() >= 400
                ? MediaType.APPLICATION_PROBLEM_JSON_VALUE : MediaType.APPLICATION_JSON_VALUE);
        response.getOutputStream().write(stored.body().getBytes(StandardCharsets.UTF_8));
    }

    private static StoredResponse run(FilterChain chain, HttpServletRequest request,
            ContentCachingResponseWrapper response) {
        try {
            chain.doFilter(request, response);
        } catch (IOException | ServletException e) {
            throw new IllegalStateException("Request failed", e);
        }
        return new StoredResponse(response.getStatus(),
                new String(response.getContentAsByteArray(), StandardCharsets.UTF_8));
    }

    private static String hash(HttpServletRequest request, byte[] body) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update((request.getMethod() + request.getRequestURI()).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(sha.digest(body));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The body was already read for the hash, so the controller reads this copy. */
    private static class CachedBodyRequest extends HttpServletRequestWrapper {

        private final ByteArrayInputStream body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = new ByteArrayInputStream(body);
        }

        @Override
        public ServletInputStream getInputStream() {
            return new ServletInputStream() {
                @Override public int read() { return body.read(); }
                @Override public int read(byte[] b, int off, int len) { return body.read(b, off, len); }
                @Override public boolean isFinished() { return body.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) { throw new UnsupportedOperationException(); }
            };
        }
    }
}
