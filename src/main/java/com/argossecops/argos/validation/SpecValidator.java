package com.argossecops.argos.validation;

import com.argossecops.argos.util.JsonHelper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;

public class SpecValidator {
    private static final Logger logger = Logger.getLogger(SpecValidator.class.getName());

    private final String baseUrl;
    private final String apiKey;
    private final HttpClient httpClient;

    private Map<String, Object> cachedSpec = null;
    private long lastFetch = 0;
    private final long ttlMs = 3600 * 1000; // 1 hour

    public SpecValidator(String baseUrl, String apiKey, HttpClient httpClient) {
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.httpClient = httpClient != null ? httpClient : HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    public void initialize() {
        try {
            fetchAndLoad();
        } catch (Exception e) {
            logger.log(Level.WARNING, "[Argos-SDK] Spec validator will retry/initialize on demand: " + e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private synchronized void fetchAndLoad() throws Exception {
        String url = baseUrl + "/api/v1/spec";
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", "application/json")
                .header("X-API-Key", apiKey)
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() != 200) {
            throw new Exception("failed to fetch spec from gateway: status code " + response.statusCode());
        }

        Map<String, Object> data = JsonHelper.parseJson(response.body());
        Object specData = data.get("spec");

        if (specData == null) {
            throw new Exception("fetched empty openapi spec");
        }

        if (specData instanceof String) {
            this.cachedSpec = JsonHelper.parseJson((String) specData);
        } else if (specData instanceof Map) {
            this.cachedSpec = (Map<String, Object>) specData;
        }

        this.lastFetch = System.currentTimeMillis();
        Map<String, Object> paths = (Map<String, Object>) cachedSpec.getOrDefault("paths", Collections.emptyMap());
        logger.info("[Argos-SDK] OpenAPI spec fetched and loaded successfully (" + paths.size() + " paths)");
    }

    private void ensureFresh() {
        boolean needRefresh = cachedSpec == null || (System.currentTimeMillis() - lastFetch > ttlMs);
        if (needRefresh) {
            try {
                fetchAndLoad();
            } catch (Exception e) {
                logger.log(Level.WARNING, "[Argos-SDK] Background spec refresh failed: " + e.getMessage());
                // Postpone next refresh by 5 minutes
                lastFetch = System.currentTimeMillis() - ttlMs + (300 * 1000);
            }
        }
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> validate(String method, String path, Map<String, String> headers, Map<String, String> query, String body) {
        ensureFresh();
        if (cachedSpec == null) {
            return null;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("valid", true);
        result.put("route_matched", false);
        
        List<Map<String, Object>> violations = new ArrayList<>();
        result.put("violations", violations);

        Map<String, Object> paths = (Map<String, Object>) cachedSpec.getOrDefault("paths", Collections.emptyMap());
        String matchedPattern = null;
        Map<String, Object> pathItem = null;

        // Route matching
        for (String pattern : paths.keySet()) {
            String regex = openApiPathToRegExp(pattern);
            if (path.matches(regex)) {
                matchedPattern = pattern;
                pathItem = (Map<String, Object>) paths.get(pattern);
                break;
            }
        }

        if (matchedPattern == null || pathItem == null) {
            result.put("valid", false);
            result.put("route_matched", false);
            
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("type", "UNKNOWN_ROUTE");
            v.put("message", "No route matched in spec");
            v.put("severity", 80);
            violations.add(v);
            return result;
        }

        result.put("route_matched", true);
        result.put("matched_path", matchedPattern);

        String normalizedMethod = method.toLowerCase();
        Map<String, Object> operation = (Map<String, Object>) pathItem.get(normalizedMethod);
        if (operation == null) {
            result.put("valid", false);
            
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("type", "UNKNOWN_ROUTE");
            v.put("message", "Method " + method.toUpperCase() + " not allowed for path " + matchedPattern);
            v.put("severity", 80);
            violations.add(v);
            return result;
        }

        // Body validation
        if (body != null && !body.isEmpty() && operation.containsKey("requestBody")) {
            Map<String, Object> requestBody = (Map<String, Object>) operation.get("requestBody");
            Map<String, Object> content = (Map<String, Object>) requestBody.getOrDefault("content", Collections.emptyMap());
            Map<String, Object> jsonContent = (Map<String, Object>) content.getOrDefault("application/json", Collections.emptyMap());
            Map<String, Object> schema = (Map<String, Object>) jsonContent.get("schema");

            if (schema != null) {
                try {
                    Object parsedBody = JsonHelper.parseJson(body);
                    if (parsedBody instanceof Map && ((Map<?,?>)parsedBody).isEmpty() && !body.startsWith("{")) {
                        // Not a JSON object, check if it's array
                        parsedBody = body; // fallback
                    }
                    validateSchema(parsedBody, schema, "", violations);

                    if (!violations.isEmpty()) {
                        result.put("valid", false);
                    }
                } catch (Exception e) {
                    result.put("valid", false);
                    
                    Map<String, Object> v = new LinkedHashMap<>();
                    v.put("type", "TYPE_MISMATCH");
                    v.put("message", "Body validation error: " + e.getMessage());
                    v.put("severity", 30);
                    violations.add(v);
                }
            }
        }

        return result;
    }

    private String openApiPathToRegExp(String path) {
        return "^" + path.replaceAll("\\{[^}]+\\}", "([^/]+)") + "$";
    }

    @SuppressWarnings("unchecked")
    private void validateSchema(Object data, Map<String, Object> schema, String fieldPath, List<Map<String, Object>> violations) {
        // Resolve $ref
        if (schema.containsKey("$ref")) {
            String ref = (String) schema.get("$ref");
            Map<String, Object> refSchema = resolveRef(ref);
            if (refSchema != null) {
                validateSchema(data, refSchema, fieldPath, violations);
            }
            return;
        }

        String type = (String) schema.get("type");
        if (type == null) {
            return;
        }

        if ("object".equals(type)) {
            if (!(data instanceof Map)) {
                Map<String, Object> v = new LinkedHashMap<>();
                v.put("type", "TYPE_MISMATCH");
                v.put("field", fieldPath);
                v.put("message", "Expected object, got " + (data != null ? data.getClass().getSimpleName() : "null"));
                v.put("severity", 30);
                violations.add(v);
                return;
            }

            Map<String, Object> dataMap = (Map<String, Object>) data;

            // Required fields
            if (schema.containsKey("required")) {
                List<String> required = (List<String>) schema.get("required");
                for (String reqField : required) {
                    if (!dataMap.containsKey(reqField) || dataMap.get(reqField) == null || "".equals(dataMap.get(reqField))) {
                        String field = fieldPath.isEmpty() ? reqField : fieldPath + "." + reqField;
                        Map<String, Object> v = new LinkedHashMap<>();
                        v.put("type", "INVALID_BODY");
                        v.put("field", field);
                        v.put("message", "Field '" + reqField + "' is required");
                        v.put("severity", 50);
                        violations.add(v);
                    }
                }
            }

            // Properties
            if (schema.containsKey("properties")) {
                Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
                for (String propName : properties.keySet()) {
                    if (dataMap.containsKey(propName) && dataMap.get(propName) != null) {
                        String propPath = fieldPath.isEmpty() ? propName : fieldPath + "." + propName;
                        validateSchema(dataMap.get(propName), (Map<String, Object>) properties.get(propName), propPath, violations);
                    }
                }
            }
        } else if ("array".equals(type)) {
            if (!(data instanceof List)) {
                Map<String, Object> v = new LinkedHashMap<>();
                v.put("type", "TYPE_MISMATCH");
                v.put("field", fieldPath);
                v.put("message", "Expected array, got " + (data != null ? data.getClass().getSimpleName() : "null"));
                v.put("severity", 30);
                violations.add(v);
                return;
            }

            List<Object> list = (List<Object>) data;
            if (schema.containsKey("items")) {
                Map<String, Object> itemsSchema = (Map<String, Object>) schema.get("items");
                for (int i = 0; i < list.size(); i++) {
                    String itemPath = fieldPath.isEmpty() ? "[" + i + "]" : fieldPath + ".[" + i + "]";
                    validateSchema(list.get(i), itemsSchema, itemPath, violations);
                }
            }
        } else if ("string".equals(type)) {
            if (!(data instanceof String)) {
                Map<String, Object> v = new LinkedHashMap<>();
                v.put("type", "TYPE_MISMATCH");
                v.put("field", fieldPath);
                v.put("message", "Expected string, got " + (data != null ? data.getClass().getSimpleName() : "null"));
                v.put("severity", 30);
                violations.add(v);
            }
        } else if ("integer".equals(type) || "number".equals(type)) {
            if (!(data instanceof Number)) {
                Map<String, Object> v = new LinkedHashMap<>();
                v.put("type", "TYPE_MISMATCH");
                v.put("field", fieldPath);
                v.put("message", "Expected number, got " + (data != null ? data.getClass().getSimpleName() : "null"));
                v.put("severity", 30);
                violations.add(v);
            }
        } else if ("boolean".equals(type)) {
            if (!(data instanceof Boolean) && !"true".equals(data) && !"false".equals(data)) {
                Map<String, Object> v = new LinkedHashMap<>();
                v.put("type", "TYPE_MISMATCH");
                v.put("field", fieldPath);
                v.put("message", "Expected boolean, got " + (data != null ? data.getClass().getSimpleName() : "null"));
                v.put("severity", 30);
                violations.add(v);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> resolveRef(String ref) {
        if (ref.startsWith("#/components/schemas/")) {
            String name = ref.substring("#/components/schemas/".length());
            Map<String, Object> components = (Map<String, Object>) cachedSpec.get("components");
            if (components != null) {
                Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
                if (schemas != null) {
                    return (Map<String, Object>) schemas.get(name);
                }
            }
        }
        return null;
    }
}
