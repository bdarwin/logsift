package logsift.forms;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A grid as an office has them: services to configure, with three cells wrong to show. */
public final class FormsSample {
    private FormsSample() {}

    public static LogsiftGrid.Builder servicesBuilder() {
        return LogsiftGrid.builder()
                .locale(Locale.US)
                .column("name").title("Service").text().key()
                .column("host").title("Host").required()
                        .validate(String.class, s -> !s.contains(" "), "A host has no spaces").width(22)
                .column("protocol").title("Protocol").choice("TCP", "UDP", "HTTP", "HTTPS", "gRPC").defaultValue("TCP")
                .column("port").title("Port").number(1, 65535).required()
                .column("enabled").title("Enabled").checkbox().defaultValue(true)
                .column("owner").title("Owner").choice("Identity", "Orders", "Payments", "Platform", "Search")
                .column("start").title("Start date").date()
                .column("config").title("Config file").file().width(24);
    }

    public static LogsiftGrid services() {
        return servicesBuilder().rows(serviceRows()).build();
    }

    public static List<Map<String, Object>> serviceRows() {
        Object[][] data = {
            {"orders-api", "orders-01.prod.internal", "HTTPS", 8443, true, "Orders", "2026-03-02", "/etc/orders/api.yaml"},
            {"payments-gw", "pay-gw.prod.internal", "HTTPS", 443, true, "Payments", "2025-11-17", "/etc/payments/gateway.yaml"},
            {"inventory-sync", "inv-02.prod.internal", "gRPC", 50051, true, "Platform", "2026-01-12", "/opt/inventory/sync.toml"},
            {"metrics-relay", "metrics.prod.internal", "UDP", 8125, true, "Platform", "2024-09-30", "/etc/metrics/relay.conf"},
            {"auth-service", "auth-01.prod.internal", "HTTPS", "99999", true, "Identity", "2026-06-01", "/etc/auth/service.yaml"},
            {"search-indexer", "search-03.prod.internal", "TCP", 9300, false, "Search", "2025-05-21", "/srv/search/indexer.yml"},
            {"mail-relay", "", "TCP", 25, false, "Platform", "2023-12-04", "/etc/postfix/main.cf"},
            {"billing-export", "billing.prod.internal", "SFTP", 22, true, "Payments", "2026-02-28", "/etc/billing/export.json"},
        };
        String[] names = {"name", "host", "protocol", "port", "enabled", "owner", "start", "config"};
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object[] d : data) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (int i = 0; i < names.length; i++) {
                m.put(names[i], d[i]);
            }
            rows.add(m);
        }
        return rows;
    }
}
