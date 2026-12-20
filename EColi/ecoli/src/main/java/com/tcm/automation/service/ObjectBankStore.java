package com.tcm.automation.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcm.automation.model.ActionCatalog;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.Locator;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.automation.model.ObjectBankItem;
import com.tcm.automation.service.ValidationException.Problem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Where each project's Object Bank is kept: data/automation/objectbank/&lt;projectId&gt;.json. It also swaps an
 * action's "From Object Bank" locator for the item's own locator just before a run (or a Test locator).
 */
@Component
public class ObjectBankStore {

    private static final Logger log = LoggerFactory.getLogger(ObjectBankStore.class);
    private static final String FOLDER = "objectbank";
    private static final TypeReference<List<ObjectBankItem>> LIST = new TypeReference<>() {};

    private final Map<String, List<ObjectBankItem>> byProject = new ConcurrentHashMap<>();
    private final ObjectMapper mapper;
    private final AutomationStore store;

    public ObjectBankStore(ObjectMapper mapper, AutomationStore store) {
        this.mapper = mapper;
        this.store = store;
        load();
    }

    /** A copy of the project's items, oldest first. */
    public List<ObjectBankItem> items(String projectId) {
        List<ObjectBankItem> list = byProject.get(projectId);
        return list == null ? new ArrayList<>() : list.stream().map(this::copy).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    }

    public Optional<ObjectBankItem> find(String projectId, String id) {
        List<ObjectBankItem> list = byProject.get(projectId);
        if (list == null || id == null) return Optional.empty();
        return list.stream().filter(i -> id.equals(i.id)).findFirst().map(this::copy);
    }

    public synchronized void save(String projectId, List<ObjectBankItem> items) {
        try {
            store.save(key(projectId), mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(items));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not save the Object Bank", e);
        }
        byProject.put(projectId, new ArrayList<>(items));
    }

    public synchronized void deleteProject(String projectId) {
        byProject.remove(projectId);
        store.delete(key(projectId));
    }

    // ------------------------------------------------------------------ looking items up

    /** Problems for actions in a step that point to an item this project doesn't have (any more). */
    public List<Problem> missing(String projectId, Step st, int stepNumber) {
        List<Problem> out = new ArrayList<>();
        for (int i = 0; i < st.actions.size(); i++) {
            Action a = st.actions.get(i);
            ActionCatalog.ActionType t = ActionCatalog.type(a.type);
            List<String[]> places = new ArrayList<>(); // {field, bankId}
            if (a.locator != null) places.add(new String[]{"locator.bankId", "object_bank".equals(a.locator.type) ? a.locator.bankId : null});
            for (String key : com.tcm.automation.model.Locators.fieldKeys(a.type)) {
                Locator nested = a.fields == null ? null : com.tcm.automation.model.Locators.of(a.fields.get(key));
                if (nested != null) places.add(new String[]{key + ".bankId", "object_bank".equals(nested.type) ? nested.bankId : null});
            }
            for (String[] p : places) {
                if (p[1] == null || p[1].isBlank() || find(projectId, p[1]).isPresent()) continue;
                out.add(new Problem(st.id, stepNumber, st.name, a.id, i + 1, t == null ? null : t.name(), p[0], "Object Bank item",
                        "This Object Bank item isn't there any more. Choose another one."));
            }
        }
        return out;
    }

    /** Swaps every "From Object Bank" locator in the script (a private copy) for the item's locator. Returns what it couldn't find. */
    public List<Problem> resolve(AutomationScript s) {
        List<Problem> out = new ArrayList<>();
        for (int i = 0; i < s.steps.size(); i++) {
            out.addAll(missing(s.projectId, s.steps.get(i), i + 1));
            resolve(s.projectId, s.steps.get(i));
        }
        return out;
    }

    /** The same for one step (for Test locator, where the step comes from the editor). */
    public void resolve(String projectId, Step st) {
        for (Action a : st.actions) {
            a.locator = lookUp(projectId, a.locator);
            for (String key : com.tcm.automation.model.Locators.fieldKeys(a.type)) {
                Locator nested = a.fields == null ? null : com.tcm.automation.model.Locators.of(a.fields.get(key));
                if (nested != null && "object_bank".equals(nested.type)) a.fields.put(key, com.tcm.automation.model.Locators.toField(lookUp(projectId, nested)));
            }
        }
    }

    private Locator lookUp(String projectId, Locator l) {
        if (l == null || !"object_bank".equals(l.type)) return l;
        Optional<ObjectBankItem> item = find(projectId, l.bankId);
        if (item.isEmpty() || item.get().locator == null) return l;
        Locator c = mapper.convertValue(item.get().locator, Locator.class);
        c.bankId = l.bankId;
        c.bankName = item.get().name;
        return c;
    }

    /** Whether an action uses this item. */
    public static boolean uses(Action a, String itemId) {
        if (a.locator != null && "object_bank".equals(a.locator.type) && Objects.equals(a.locator.bankId, itemId)) return true;
        for (String key : com.tcm.automation.model.Locators.fieldKeys(a.type)) {
            Locator nested = a.fields == null ? null : com.tcm.automation.model.Locators.of(a.fields.get(key));
            if (nested != null && "object_bank".equals(nested.type) && Objects.equals(nested.bankId, itemId)) return true;
        }
        return false;
    }

    private ObjectBankItem copy(ObjectBankItem i) {
        return mapper.convertValue(i, ObjectBankItem.class);
    }

    private void load() {
        for (String k : store.list(FOLDER)) {
            if (!k.endsWith(".json")) continue;
            try {
                List<ObjectBankItem> items = mapper.readValue(store.read(k).orElseThrow(), LIST);
                String projectId = k.substring(FOLDER.length() + 1, k.length() - ".json".length());
                byProject.put(projectId, new ArrayList<>(items));
            } catch (IOException | RuntimeException e) {
                log.warn("Could not read {}: {}", k, e.getMessage());
            }
        }
    }

    private static String key(String projectId) {
        return FOLDER + "/" + projectId + ".json";
    }
}
