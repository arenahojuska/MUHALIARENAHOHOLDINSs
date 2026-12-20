package com.tcm.automation.service;

import com.tcm.automation.model.ActionCatalog;
import com.tcm.automation.model.AutomationScript;
import com.tcm.automation.model.AutomationScript.Action;
import com.tcm.automation.model.AutomationScript.Locator;
import com.tcm.automation.model.AutomationScript.Step;
import com.tcm.automation.model.ObjectBankItem;
import com.tcm.automation.runner.LocatorBuilder;
import com.tcm.automation.service.ValidationException.Problem;
import com.tcm.service.SuiteService;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;

/** A project's Object Bank: named locators that actions can share. Only the project's owner sees it. */
@Service
public class ObjectBankService {

    public static final int MAX_NAME = 80;
    public static final int MAX_DESCRIPTION = 500;
    public static final int MAX_ITEMS = 500;

    /** Where an item is used. */
    public record Usage(String scriptId, String scriptName, String stepId, int stepNumber, String stepName, String actionId, int actionNumber, String actionName) {
        public String text() {
            return scriptName + " › Step " + stepNumber + " (" + stepName + ") › Action " + actionNumber + " (" + actionName + ")";
        }
    }

    /** An item as the Object Bank page shows it. */
    public record View(String id, String name, String description, Locator locator, String describe, List<Usage> usages,
                       Instant updatedAt, String updatedBy) {}

    /** What the page sends to add or change an item. */
    public record Change(String name, String description, Locator locator) {}

    private final ObjectBankStore bank;
    private final ScriptService scripts;
    private final SuiteService suites;

    public ObjectBankService(ObjectBankStore bank, ScriptService scripts, SuiteService suites) {
        this.bank = bank;
        this.scripts = scripts;
        this.suites = suites;
    }

    private void ownProject(String ownerId, String projectId) {
        suites.project(projectId, ownerId).orElseThrow(() -> new NoSuchElementException("Project not found"));
    }

    public List<View> list(String ownerId, String projectId) {
        ownProject(ownerId, projectId);
        return bank.items(projectId).stream().map(i -> view(ownerId, i)).toList();
    }

    public View get(String ownerId, String projectId, String id) {
        ownProject(ownerId, projectId);
        return view(ownerId, bank.find(projectId, id).orElseThrow(() -> new NoSuchElementException("Object Bank item not found")));
    }

    public synchronized View create(String ownerId, String by, String projectId, Change c) {
        ownProject(ownerId, projectId);
        List<ObjectBankItem> items = bank.items(projectId);
        if (items.size() >= MAX_ITEMS) throw new ValidationException("The Object Bank can hold at most " + MAX_ITEMS + " items.");
        ObjectBankItem i = new ObjectBankItem();
        i.id = "ob" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        i.ownerId = ownerId;
        i.projectId = projectId;
        i.createdAt = i.updatedAt = Instant.now();
        i.createdBy = i.updatedBy = by;
        apply(i, c, items);
        items.add(i);
        bank.save(projectId, items);
        return view(ownerId, i);
    }

    public synchronized View update(String ownerId, String by, String projectId, String id, Change c) {
        ownProject(ownerId, projectId);
        List<ObjectBankItem> items = bank.items(projectId);
        ObjectBankItem i = items.stream().filter(x -> id.equals(x.id)).findFirst().orElseThrow(() -> new NoSuchElementException("Object Bank item not found"));
        apply(i, c, items);
        i.updatedAt = Instant.now();
        i.updatedBy = by;
        bank.save(projectId, items);
        return view(ownerId, i);
    }

    /** An item that's in use can't be deleted: the message says where it's used. */
    public synchronized void delete(String ownerId, String projectId, String id) {
        ownProject(ownerId, projectId);
        List<ObjectBankItem> items = bank.items(projectId);
        ObjectBankItem i = items.stream().filter(x -> id.equals(x.id)).findFirst().orElseThrow(() -> new NoSuchElementException("Object Bank item not found"));
        List<Usage> used = usages(ownerId, projectId, id);
        if (!used.isEmpty()) {
            List<Problem> where = new ArrayList<>();
            where.add(Problem.general("\"" + i.name + "\" is used in " + used.size() + " action" + (used.size() == 1 ? "" : "s")
                    + ", so it can't be deleted. Change " + (used.size() == 1 ? "that action" : "those actions") + " to another locator first."));
            for (Usage u : used) where.add(new Problem(u.stepId(), u.stepNumber(), u.stepName(), u.actionId(), u.actionNumber(), u.actionName(), null, null, u.text()));
            throw new ValidationException(where);
        }
        items.removeIf(x -> id.equals(x.id));
        bank.save(projectId, items);
    }

    /** Every action in the project's scripts that uses the item. */
    public List<Usage> usages(String ownerId, String projectId, String id) {
        List<Usage> out = new ArrayList<>();
        for (AutomationScript s : scripts.inProject(ownerId, projectId)) {
            for (int si = 0; si < s.steps.size(); si++) {
                Step st = s.steps.get(si);
                for (int ai = 0; ai < st.actions.size(); ai++) {
                    Action a = st.actions.get(ai);
                    if (!ObjectBankStore.uses(a, id)) continue;
                    ActionCatalog.ActionType t = ActionCatalog.type(a.type);
                    out.add(new Usage(s.id, s.name, st.id, si + 1, st.name, a.id, ai + 1, t == null ? a.type : t.name()));
                }
            }
        }
        return out;
    }

    private void apply(ObjectBankItem i, Change c, List<ObjectBankItem> all) {
        List<Problem> out = new ArrayList<>();
        String name = c == null || c.name() == null ? "" : c.name().trim().replaceAll("\\s+", " ");
        if (name.isEmpty()) out.add(problem("name", "Name", "Give the item a name."));
        else if (name.length() > MAX_NAME) out.add(problem("name", "Name", "The name is too long (" + MAX_NAME + " characters at most)."));
        else if (all.stream().anyMatch(x -> !Objects.equals(x.id, i.id) && x.name.toLowerCase(Locale.ROOT).equals(name.toLowerCase(Locale.ROOT)))) {
            out.add(problem("name", "Name", "There is already an item called " + name + " in this Object Bank."));
        }
        String description = c == null || c.description() == null || c.description().isBlank() ? null : c.description().trim();
        if (description != null && description.length() > MAX_DESCRIPTION) out.add(problem("description", "Description", "The description is too long (" + MAX_DESCRIPTION + " characters at most)."));
        Locator l = c == null ? null : c.locator();
        if (l != null && "object_bank".equals(l.type)) {
            out.add(problem("locator.type", "Locator type", "An Object Bank item needs its own locator. Choose another locator type."));
        } else {
            for (String[] p : ScriptValidator.locator(l, true)) out.add(problem(p[0], p[1], p[2]));
        }
        if (!out.isEmpty()) throw new ValidationException(out);
        l.bankId = null;
        l.bankName = null;
        i.name = name;
        i.description = description;
        i.locator = l;
    }

    private View view(String ownerId, ObjectBankItem i) {
        String describe = i.locator == null ? "" : LocatorBuilder.describe(i.locator);
        return new View(i.id, i.name, i.description, i.locator, describe, usages(ownerId, i.projectId, i.id), i.updatedAt, i.updatedBy);
    }

    private static Problem problem(String field, String label, String message) {
        return new Problem(null, 0, null, null, 0, null, field, label, message);
    }
}
