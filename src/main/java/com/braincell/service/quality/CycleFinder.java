package com.braincell.service.quality;

import com.braincell.model.architecture.Component;
import com.braincell.model.architecture.InjectionRef;

import java.util.*;

/**
 * Finds circular dependencies in the injection graph (Tarjan's strongly connected components).
 * Each group is reported once, as one concrete cycle through its members so it can be read as a path.
 */
final class CycleFinder {

    private final Map<String, List<String>> edges = new TreeMap<>();
    private final Map<String, Integer> index = new HashMap<>();
    private final Map<String, Integer> lowLink = new HashMap<>();
    private final Deque<String> stack = new ArrayDeque<>();
    private final Set<String> onStack = new HashSet<>();
    private final List<List<String>> cycles = new ArrayList<>();
    private int counter;

    CycleFinder(Map<String, Component> components) {
        components.values().forEach(c -> edges.put(c.id(), c.dependsOn().stream()
                .map(InjectionRef::componentId)
                .filter(components::containsKey)
                .distinct()
                .sorted()
                .toList()));
    }

    List<List<String>> cycles() {
        for (String node : edges.keySet()) {
            if (!index.containsKey(node)) {
                connect(node);
            }
        }
        cycles.sort(Comparator.comparing(List::getFirst));
        return cycles;
    }

    private void connect(String node) {
        index.put(node, counter);
        lowLink.put(node, counter);
        counter++;
        stack.push(node);
        onStack.add(node);
        for (String next : edges.get(node)) {
            if (!index.containsKey(next)) {
                connect(next);
                lowLink.put(node, Math.min(lowLink.get(node), lowLink.get(next)));
            } else if (onStack.contains(next)) {
                lowLink.put(node, Math.min(lowLink.get(node), index.get(next)));
            }
        }
        if (lowLink.get(node).equals(index.get(node))) {
            Set<String> group = new TreeSet<>();
            String member;
            do {
                member = stack.pop();
                onStack.remove(member);
                group.add(member);
            } while (!member.equals(node));
            if (group.size() > 1 || edges.get(node).contains(node)) {
                cycles.add(path(group));
            }
        }
    }

    /**
     * A cycle inside the group, starting from its first member in alphabetical order.
     */
    private List<String> path(Set<String> group) {
        String start = group.iterator().next();
        List<String> path = new ArrayList<>();
        return walk(start, start, group, path, new HashSet<>()) ? path : new ArrayList<>(group);
    }

    private boolean walk(String node, String start, Set<String> group, List<String> path, Set<String> visited) {
        path.add(node);
        visited.add(node);
        for (String next : edges.get(node)) {
            if (next.equals(start)) {
                return true;
            }
            if (group.contains(next) && !visited.contains(next) && walk(next, start, group, path, visited)) {
                return true;
            }
        }
        path.removeLast();
        return false;
    }
}
