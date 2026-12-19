package name.abuchen.portfolio.rest.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.SecurityPrice;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.rest.internal.ApiException.FieldError;

/**
 * Reads and writes the historical prices of an instrument. A write is a merge
 * keyed by date: a value sets the price of that day, null removes it, and
 * every other day is left alone.
 */
@SuppressWarnings("nls")
public final class PricesHandler
{
    /** what a write did, for the response and the change log */
    public record Result(String instrumentName, int set, int removed, JsonObject entity)
    {
    }

    private static final Set<String> FIELDS = Set.of("prices");

    private PricesHandler()
    {
    }

    public static JsonElement list(Client client, String uuid)
    {
        var security = Entities.byUuid(client.getSecurities(), Security::getUUID, uuid);
        var items = new JsonArray();
        for (SecurityPrice price : security.getPrices())
            items.add(toJson(price));
        return EntityJson.envelope(items);
    }

    private static JsonObject toJson(SecurityPrice price)
    {
        var json = new JsonObject();
        json.addProperty("date", price.getDate().toString());
        json.add("value", EntityJson.decimal(price.getValue(), Values.Quote.precision()));
        return json;
    }

    public static Result patch(Client client, String uuid, JsonObject body)
    {
        var security = Entities.byUuid(client.getSecurities(), Security::getUUID, uuid);

        var errors = new ArrayList<FieldError>();
        for (var field : body.keySet())
        {
            if (!FIELDS.contains(field))
                errors.add(new FieldError(field, "unknown-field", "unknown or not writable field"));
        }

        // null marks a date to remove
        var changes = new LinkedHashMap<LocalDate, Long>();
        var prices = body.get("prices");
        if (prices == null || prices.isJsonNull())
            errors.add(new FieldError("prices", "required", "required"));
        else if (!prices.isJsonArray())
            errors.add(new FieldError("prices", "invalid-type", "must be an array"));
        else
            read(prices.getAsJsonArray(), changes, errors);

        if (!errors.isEmpty())
            throw ApiException.validation(errors);

        int set = 0;
        int removed = 0;
        for (Map.Entry<LocalDate, Long> change : changes.entrySet())
        {
            if (change.getValue() == null)
            {
                var existing = security.getPrices().stream().filter(p -> p.getDate().equals(change.getKey()))
                                .findFirst();
                if (existing.isPresent())
                {
                    security.removePrice(existing.get());
                    removed++;
                }
            }
            else if (security.addPrice(new SecurityPrice(change.getKey(), change.getValue())))
            {
                set++;
            }
        }

        if (set + removed > 0)
            client.markDirty();

        var json = new JsonObject();
        json.addProperty("set", set);
        json.addProperty("removed", removed);
        return new Result(security.getName(), set, removed, json);
    }

    private static void read(JsonArray items, Map<LocalDate, Long> changes, List<FieldError> errors)
    {
        for (int index = 0; index < items.size(); index++)
        {
            var path = "prices[" + index + "]";
            var element = items.get(index);
            if (!element.isJsonObject())
            {
                errors.add(new FieldError(path, "invalid-type", "must be an object"));
                continue;
            }
            var item = element.getAsJsonObject();
            for (var field : item.keySet())
            {
                if (!field.equals("date") && !field.equals("value"))
                    errors.add(new FieldError(path + "." + field, "unknown-field", "unknown field"));
            }

            var date = date(item.get("date"), path + ".date", errors);
            var hasValue = item.has("value");
            var value = hasValue ? value(item.get("value"), path + ".value", errors) : null;
            if (!hasValue)
                errors.add(new FieldError(path + ".value", "required", "a number, or null to remove the price"));

            if (date != null && changes.containsKey(date))
                errors.add(new FieldError(path + ".date", "invalid-value", "the same date appears twice"));
            else if (date != null && hasValue && (value != null || item.get("value").isJsonNull()))
                changes.put(date, value);
        }
    }

    private static LocalDate date(JsonElement element, String path, List<FieldError> errors)
    {
        if (element == null || element.isJsonNull())
        {
            errors.add(new FieldError(path, "required", "required"));
            return null;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
        {
            errors.add(new FieldError(path, "invalid-type", "must be a string"));
            return null;
        }
        try
        {
            return LocalDate.parse(element.getAsString());
        }
        catch (DateTimeParseException e)
        {
            errors.add(new FieldError(path, "invalid-value", "must be YYYY-MM-DD"));
            return null;
        }
    }

    private static Long value(JsonElement element, String path, List<FieldError> errors)
    {
        if (element.isJsonNull())
            return null;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber())
        {
            errors.add(new FieldError(path, "invalid-type", "must be a number or null"));
            return null;
        }
        BigDecimal number = element.getAsBigDecimal();
        if (number.signum() <= 0)
        {
            errors.add(new FieldError(path, "invalid-range", "must be greater than zero"));
            return null;
        }
        try
        {
            return number.movePointRight(Values.Quote.precision()).longValueExact();
        }
        catch (ArithmeticException e)
        {
            errors.add(new FieldError(path, "invalid-value", "at most " + Values.Quote.precision()
                            + " decimal places"));
            return null;
        }
    }
}
