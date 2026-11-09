package local.zeta.api.journal.response;

import com.github.tomakehurst.wiremock.stubbing.StubMapping;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class JournalRequestDetailResponse {
    private final JournalRequestSummaryResponse summary;
    private final RequestDetails request;
    private final ResponseDetails response;
    private final MappingDetails mapping;

    private JournalRequestDetailResponse(JournalRequestSummaryResponse summary, RequestDetails request,
                                         ResponseDetails response, MappingDetails mapping) {
        this.summary = summary;
        this.request = request;
        this.response = response;
        this.mapping = mapping;
    }

    public static JournalRequestDetailResponse from(Map<String, Object> detail) {
        Map<?, ?> mapping = (Map<?, ?>) detail.get("mapping");
        return new JournalRequestDetailResponse(JournalRequestSummaryResponse.from(detail),
                RequestDetails.from((Map<?, ?>) detail.get("request")),
                ResponseDetails.from((Map<?, ?>) detail.get("response")),
                mapping == null ? null : MappingDetails.from(mapping));
    }

    public String getId() {
        return summary.getId();
    }

    public String getTimestamp() {
        return summary.getTimestamp();
    }

    public String getScenario() {
        return summary.getScenario();
    }

    public boolean isNoScenario() {
        return summary.isNoScenario();
    }

    public String getMethod() {
        return summary.getMethod();
    }

    public String getUrl() {
        return summary.getUrl();
    }

    public Integer getStatus() {
        return summary.getStatus();
    }

    public boolean isMatched() {
        return summary.isMatched();
    }

    public RequestDetails getRequest() {
        return request;
    }

    public ResponseDetails getResponse() {
        return response;
    }

    public MappingDetails getMapping() {
        return mapping;
    }

    private static Map<String, List<String>> copyHeaders(Object value) {
        if (value == null) return null;
        Map<String, List<String>> headers = new LinkedHashMap<>();
        for (Map.Entry<?, ?> header : ((Map<?, ?>) value).entrySet()) {
            List<String> values = new ArrayList<>();
            for (Object item : (List<?>) header.getValue()) {
                values.add((String) item);
            }
            headers.put((String) header.getKey(), Collections.unmodifiableList(values));
        }
        return Collections.unmodifiableMap(headers);
    }

    static final class RequestDetails {
        private final String timestamp;
        private final String method;
        private final String url;
        private final Map<String, List<String>> headers;
        private final String body;

        private RequestDetails(String timestamp, String method, String url, Map<String, List<String>> headers,
                               String body) {
            this.timestamp = timestamp;
            this.method = method;
            this.url = url;
            this.headers = headers;
            this.body = body;
        }

        static RequestDetails from(Map<?, ?> data) {
            return new RequestDetails((String) data.get("timestamp"), (String) data.get("method"),
                    (String) data.get("url"), copyHeaders(data.get("headers")),
                    (String) data.get("body"));
        }

        public String getTimestamp() {
            return timestamp;
        }

        public String getMethod() {
            return method;
        }

        public String getUrl() {
            return url;
        }

        public Map<String, List<String>> getHeaders() {
            return headers;
        }

        public String getBody() {
            return body;
        }
    }

    static final class ResponseDetails {
        private final Integer status;
        private final Map<String, List<String>> headers;
        private final String body;
        private final String fault;

        private ResponseDetails(Integer status, Map<String, List<String>> headers, String body,
                                String fault) {
            this.status = status;
            this.headers = headers;
            this.body = body;
            this.fault = fault;
        }

        static ResponseDetails from(Map<?, ?> data) {
            return new ResponseDetails((Integer) data.get("status"), copyHeaders(data.get("headers")),
                    (String) data.get("body"), (String) data.get("fault"));
        }

        public Integer getStatus() {
            return status;
        }

        public Map<String, List<String>> getHeaders() {
            return headers;
        }

        public String getBody() {
            return body;
        }

        public String getFault() {
            return fault;
        }
    }

    static final class MappingDetails {
        private final String id;
        private final StubMapping definition;
        private final MappingFileDetails file;

        private MappingDetails(String id, StubMapping definition, MappingFileDetails file) {
            this.id = id;
            this.definition = definition;
            this.file = file;
        }

        static MappingDetails from(Map<?, ?> data) {
            Map<?, ?> file = (Map<?, ?>) data.get("file");
            return new MappingDetails((String) data.get("id"), (StubMapping) data.get("definition"),
                    file == null ? null : MappingFileDetails.from(file));
        }

        public String getId() {
            return id;
        }

        public StubMapping getDefinition() {
            return definition;
        }

        public MappingFileDetails getFile() {
            return file;
        }
    }

    static final class MappingFileDetails {
        private final String path;
        private final boolean available;

        private MappingFileDetails(String path, boolean available) {
            this.path = path;
            this.available = available;
        }

        static MappingFileDetails from(Map<?, ?> data) {
            return new MappingFileDetails((String) data.get("path"), (Boolean) data.get("available"));
        }

        public String getPath() {
            return path;
        }

        public boolean isAvailable() {
            return available;
        }
    }
}
