package io.manulattice.http;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.ObjectMapper;

public record ApiError(String code, String message, UUID requestId) {
    public static UUID requestId(HttpServletRequest request) {
        return (UUID) request.getAttribute("requestId");
    }

    public static void write(
            HttpServletRequest request, HttpServletResponse response, ObjectMapper mapper,
            HttpStatus status, String code, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType("application/json");
        mapper.writeValue(response.getOutputStream(), new ApiError(code, message, requestId(request)));
    }
}
