package name.abuchen.portfolio.rest.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import name.abuchen.portfolio.model.Account;
import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.model.TaxonomyTemplate;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.rest.internal.ApiException.FieldError;

/**
 * Reads taxonomies, creates one from a template, and places instruments in
 * their classifications. Placing an instrument replaces where it stood in that
 * taxonomy; other taxonomies are left alone.
 */
@SuppressWarnings("nls")
public final class TaxonomiesHandler
{
    /** what a write did, for the response and the change log */
    public record Result(String taxonomyName, int changed, JsonObject entity)
    {
    }

    private static final Set<String> CREATE_FIELDS = Set.of("template", "name");
    private static final Set<String> PATCH_FIELDS = Set.of("assignments");
    private static final Set<String> ASSIGNMENT_FIELDS = Set.of("instrument", "classification", "weight");

    private TaxonomiesHandler()
    {
    }

    public static JsonElement list(Client client)
    {
        return EntityJson.envelope(client.getTaxonomies(), TaxonomiesHandler::toJson);
    }

    private static JsonObject toJson(Taxonomy taxonomy)
    {
        var json = new JsonObject();
        json.addProperty("id", taxonomy.getId());
        json.addProperty("name", taxonomy.getName());
        var classifications = new JsonArray();
        for (Classification c : taxonomy.getAllClassifications())
        {
            if (c.getParent() == null)
                continue;
            var item = new JsonObject();
            item.addProperty("id", c.getId());
            item.addProperty("key", c.getKey());
            item.addProperty("name", c.getName());
            item.addProperty("parentId", c.getParent().getParent() == null ? null : c.getParent().getId());
            var assignments = new JsonArray();
            for (Assignment a : c.getAssignments())
            {
                var assignment = new JsonObject();
                if (a.getInvestmentVehicle() instanceof Security security)
                    assignment.addProperty("instrument", security.getUUID());
                else if (a.getInvestmentVehicle() instanceof Account account)
                    assignment.addProperty("cashAccount", account.getUUID());
                assignment.add("weight", EntityJson.decimal(a.getWeight(), Values.Weight.precision() + 2));
                assignments.add(assignment);
            }
            item.add("assignments", assignments);
            classifications.add(item);
        }
        json.add("classifications", classifications);
        return json;
    }

    public static Result create(Client client, JsonObject body)
    {
        var errors = new ArrayList<FieldError>();
        unknownFields(body, CREATE_FIELDS, "", errors);
        var templateId = Fields.text(body, "template", true, errors);
        var name = Fields.text(body, "name", false, errors);

        TaxonomyTemplate template = templateId == null ? null : TaxonomyTemplate.byId(templateId);
        if (templateId != null && template == null)
            errors.add(new FieldError("template", "invalid-value", "one of " + TaxonomyTemplate.list().stream()
                            .map(TaxonomyTemplate::getId).collect(Collectors.joining(", "))));
        if (name != null && name.isBlank())
            errors.add(new FieldError("name", "invalid-value", "must not be blank"));
        if (!errors.isEmpty())
            throw ApiException.validation(errors);

        Taxonomy taxonomy = template.build();
        if (name != null)
            taxonomy.setName(name);
        client.addTaxonomy(taxonomy);
        client.markDirty();
        return new Result(taxonomy.getName(), 1, toJson(taxonomy));
    }

    public static Result patch(Client client, String taxonomyId, JsonObject body)
    {
        var taxonomy = Entities.byUuid(client.getTaxonomies(), Taxonomy::getId, taxonomyId);

        var errors = new ArrayList<FieldError>();
        unknownFields(body, PATCH_FIELDS, "", errors);

        // null classification takes the instrument out of the taxonomy
        var placements = new LinkedHashMap<Security, Placement>();
        var assignments = body.get("assignments");
        if (assignments == null || assignments.isJsonNull())
            errors.add(new FieldError("assignments", "required", "required"));
        else if (!assignments.isJsonArray())
            errors.add(new FieldError("assignments", "invalid-type", "must be an array"));
        else
            read(client, taxonomy, assignments.getAsJsonArray(), placements, errors);

        if (!errors.isEmpty())
            throw ApiException.validation(errors);

        int changed = 0;
        for (Map.Entry<Security, Placement> entry : placements.entrySet())
        {
            var security = entry.getKey();
            var placement = entry.getValue();
            boolean already = placement.classification() != null && taxonomy.getClassifications(security).size() == 1
                            && placement.classification().getAssignments().stream()
                                            .anyMatch(a -> a.getInvestmentVehicle() == security
                                                            && a.getWeight() == placement.weight());
            if (already)
                continue;

            for (Classification c : taxonomy.getClassifications(security))
            {
                for (Assignment a : new ArrayList<>(c.getAssignments()))
                {
                    if (a.getInvestmentVehicle() == security)
                        c.removeAssignment(a);
                }
            }
            if (placement.classification() != null)
                placement.classification().addAssignment(new Assignment(security, placement.weight()));
            changed++;
        }

        if (changed > 0)
            client.markDirty();

        var json = new JsonObject();
        json.addProperty("changed", changed);
        return new Result(taxonomy.getName(), changed, json);
    }

    private record Placement(Classification classification, int weight)
    {
    }

    private static void read(Client client, Taxonomy taxonomy, JsonArray items, Map<Security, Placement> placements,
                    List<FieldError> errors)
    {
        for (int index = 0; index < items.size(); index++)
        {
            var path = "assignments[" + index + "]";
            var element = items.get(index);
            if (!element.isJsonObject())
            {
                errors.add(new FieldError(path, "invalid-type", "must be an object"));
                continue;
            }
            var item = element.getAsJsonObject();
            unknownFields(item, ASSIGNMENT_FIELDS, path + ".", errors);

            var nested = new ArrayList<FieldError>();
            var uuid = Fields.text(item, "instrument", true, nested);
            Security security = null;
            if (uuid != null)
            {
                security = client.getSecurities().stream().filter(s -> uuid.equals(s.getUUID())).findFirst()
                                .orElse(null);
                if (security == null)
                    nested.add(new FieldError("instrument", "invalid-value", "no instrument with this uuid"));
            }

            Classification classification = null;
            if (!item.has("classification"))
            {
                nested.add(new FieldError("classification", "required",
                                "a classification id, or null to take the instrument out"));
            }
            else if (!item.get("classification").isJsonNull())
            {
                var id = Fields.text(item, "classification", true, nested);
                if (id != null)
                {
                    classification = taxonomy.getClassificationById(id);
                    if (classification == null || classification.getParent() == null)
                    {
                        nested.add(new FieldError("classification", "invalid-value",
                                        "no classification with this id in the taxonomy"));
                        classification = null;
                    }
                }
            }

            int weight = weight(item.get("weight"), nested);

            for (var error : nested)
                errors.add(new FieldError(path + "." + error.field(), error.code(), error.message()));

            if (security != null && placements.containsKey(security))
                errors.add(new FieldError(path + ".instrument", "invalid-value",
                                "the same instrument appears twice"));
            else if (security != null && nested.isEmpty())
                placements.put(security, new Placement(classification, weight));
        }
    }

    private static int weight(JsonElement element, List<FieldError> errors)
    {
        if (element == null || element.isJsonNull())
            return Classification.ONE_HUNDRED_PERCENT;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber())
        {
            errors.add(new FieldError("weight", "invalid-type", "must be a number"));
            return 0;
        }
        BigDecimal fraction = element.getAsBigDecimal();
        if (fraction.signum() <= 0 || fraction.compareTo(BigDecimal.ONE) > 0)
        {
            errors.add(new FieldError("weight", "invalid-range", "must be greater than 0 and at most 1"));
            return 0;
        }
        return fraction.multiply(BigDecimal.valueOf(Classification.ONE_HUNDRED_PERCENT))
                        .setScale(0, RoundingMode.HALF_UP).intValue();
    }

    private static void unknownFields(JsonObject body, Set<String> allowed, String prefix, List<FieldError> errors)
    {
        for (var field : body.keySet())
        {
            if (!allowed.contains(field))
                errors.add(new FieldError(prefix + field, "unknown-field", "unknown or not writable field"));
        }
    }
}
