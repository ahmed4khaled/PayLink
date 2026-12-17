package com.paylink.paylink.architecture;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

class ModuleDependencyArchitectureTests {
    private static final Path SOURCE_ROOT = Path.of("src/main/java/com/paylink/paylink");
    private static final Pattern PACKAGE = Pattern.compile("^package com\\.paylink\\.paylink\\.([\\w]+)",
            Pattern.MULTILINE);
    private static final Pattern IMPORT = Pattern.compile("^import (?:static )?com\\.paylink\\.paylink\\.([\\w]+)",
            Pattern.MULTILINE);

    @Test
    void productionModuleDependencyGraphHasNoCycles() throws IOException {
        Map<String, Set<String>> graph = dependencyGraph();
        var cycles = findCycles(graph);

        assertTrue(cycles.isEmpty(), () -> "Production module dependency cycles found: " + cycles);
    }

    @Test
    void providerImplementationsCannotInitiateFinancialActions() throws IOException {
        var integration = readSources(SOURCE_ROOT.resolve("integration"));
        assertFalse(integration.contains("com.paylink.paylink.payments."));
        assertFalse(integration.contains("com.paylink.paylink.wallet."));
        var payment = readSources(SOURCE_ROOT.resolve("payments"));
        assertFalse(payment.contains("com.paylink.paylink.integration.aquaco."));
        assertFalse(payment.contains("com.paylink.paylink.integration.topupnet."));
    }

    @Test
    void paymentOwnsOutcomeEventAndNotificationsConsumesOnlyPaymentApi() throws IOException {
        var paymentSource = readSources(SOURCE_ROOT.resolve("payments"));
        var notificationSource = readSources(SOURCE_ROOT.resolve("notifications"));
        assertTrue(Files.exists(SOURCE_ROOT.resolve("payments/api/PaymentOutcomeEvent.java")));
        assertTrue(Files.exists(SOURCE_ROOT.resolve("payments/api/PaymentOutcomeEventMapper.java")));
        assertFalse(paymentSource.contains("com.paylink.paylink.notifications."),
                "Payment must not depend on Notifications");
        assertFalse(notificationSource.contains("com.paylink.paylink.payments.domain."));
        assertFalse(notificationSource.contains("com.paylink.paylink.payments.application."));
        assertFalse(notificationSource.contains("com.paylink.paylink.payments.infrastructure."));
        assertTrue(notificationSource.contains("com.paylink.paylink.payments.api.PaymentOutcomeEvent"));
    }

    private static String readSources(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            return paths.filter(Files::isRegularFile).filter(path -> path.toString().endsWith(".java"))
                    .map(path -> {
                        try {
                            return Files.readString(path);
                        } catch (IOException exception) {
                            throw new java.io.UncheckedIOException(exception);
                        }
                    }).collect(Collectors.joining("\n"));
        } catch (java.io.UncheckedIOException exception) {
            throw exception.getCause();
        }
    }

    private static Map<String, Set<String>> dependencyGraph() throws IOException {
        Map<String, Set<String>> graph = new HashMap<>();
        try (Stream<Path> paths = Files.walk(SOURCE_ROOT)) {
            for (Path path : paths.filter(Files::isRegularFile).filter(file -> file.toString().endsWith(".java"))
                    .toList()) {
                String source = Files.readString(path);
                Matcher packageMatcher = PACKAGE.matcher(source);
                if (!packageMatcher.find()) {
                    continue;
                }
                String owner = packageMatcher.group(1);
                Set<String> dependencies = graph.computeIfAbsent(owner, ignored -> new HashSet<>());
                Matcher imports = IMPORT.matcher(source);
                while (imports.find()) {
                    String dependency = imports.group(1);
                    if (!owner.equals(dependency)) {
                        dependencies.add(dependency);
                        graph.computeIfAbsent(dependency, ignored -> new HashSet<>());
                    }
                }
            }
        }
        return graph;
    }

    private static List<List<String>> findCycles(Map<String, Set<String>> graph) {
        List<List<String>> cycles = new ArrayList<>();
        Set<String> complete = new HashSet<>();
        for (String module : graph.keySet()) {
            findCycles(module, graph, complete, new ArrayList<>(), cycles);
        }
        return cycles.stream().distinct().collect(Collectors.toList());
    }

    private static void findCycles(String module, Map<String, Set<String>> graph, Set<String> complete,
            List<String> path, List<List<String>> cycles) {
        int cycleStart = path.indexOf(module);
        if (cycleStart >= 0) {
            List<String> cycle = new ArrayList<>(path.subList(cycleStart, path.size()));
            cycle.add(module);
            cycles.add(cycle);
            return;
        }
        if (complete.contains(module)) {
            return;
        }
        path.add(module);
        for (String dependency : graph.getOrDefault(module, Set.of())) {
            findCycles(dependency, graph, complete, path, cycles);
        }
        path.remove(path.size() - 1);
        complete.add(module);
    }
}
