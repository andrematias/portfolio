package name.abuchen.portfolio.rest.internal;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.SecurityPrice;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.rest.internal.ApiException.FieldError;

/**
 * Fibonacci retracement of a move between two dates on the historical prices of
 * an instrument, with the same levels as the chart tool: 0% at the end of the
 * move, 100% at its start.
 */
@SuppressWarnings("nls")
public final class FibonacciHandler
{
    static final double[] RATIOS = { 0, 0.236, 0.382, 0.5, 0.618, 0.786, 1 };

    private FibonacciHandler()
    {
    }

    public static JsonObject levels(Client client, String uuid, String fromParam, String toParam)
    {
        var security = Entities.byUuid(client.getSecurities(), Security::getUUID, uuid);

        var errors = new ArrayList<FieldError>();
        var from = required("from", fromParam, errors);
        var to = required("to", toParam, errors);
        if (from != null && to != null && !from.isBefore(to))
            errors.add(new FieldError("to", "invalid-range", "must be after from"));

        var start = from == null ? null : onOrBefore(security, from, "from", errors);
        var end = to == null ? null : onOrBefore(security, to, "to", errors);
        if (!errors.isEmpty())
            throw ApiException.badRequest(errors);

        var startValue = quote(start.getValue());
        var endValue = quote(end.getValue());
        var move = endValue.subtract(startValue);

        var levels = new JsonArray();
        for (double ratio : RATIOS)
        {
            var level = new JsonObject();
            level.add("ratio", EntityJson.decimal(ratio));
            level.add("value", decimal(endValue.subtract(move.multiply(BigDecimal.valueOf(ratio)))));
            levels.add(level);
        }

        var json = new JsonObject();
        json.addProperty("currencyCode", security.getCurrencyCode());
        json.add("start", point(start));
        json.add("end", point(end));
        json.add("levels", levels);

        var latest = security.getPrices().isEmpty() ? null : security.getPrices().get(security.getPrices().size() - 1);
        if (latest != null)
        {
            var point = point(latest);
            if (move.signum() != 0)
                point.add("retracement", EntityJson.decimal(endValue.subtract(quote(latest.getValue()))
                                .divide(move, MathContext.DECIMAL64).setScale(4, RoundingMode.HALF_UP).doubleValue()));
            json.add("latest", point);
        }
        return json;
    }

    private static LocalDate required(String field, String value, List<FieldError> errors)
    {
        if (value == null)
        {
            errors.add(new FieldError(field, "required", field + " is required"));
            return null;
        }
        return CalcParams.date(field, value, errors);
    }

    /** the last price on or before the date */
    private static SecurityPrice onOrBefore(Security security, LocalDate date, String field, List<FieldError> errors)
    {
        SecurityPrice found = null;
        for (SecurityPrice price : security.getPrices())
        {
            if (price.getDate().isAfter(date))
                break;
            found = price;
        }
        if (found == null)
            errors.add(new FieldError(field, "invalid-value", "the instrument has no price on or before " + date));
        return found;
    }

    private static BigDecimal quote(long value)
    {
        return BigDecimal.valueOf(value).movePointLeft(Values.Quote.precision());
    }

    /** rounded to the precision of a quote */
    private static JsonElement decimal(BigDecimal value)
    {
        return EntityJson.decimal(value.movePointRight(Values.Quote.precision()).setScale(0, RoundingMode.HALF_UP)
                        .longValueExact(), Values.Quote.precision());
    }

    private static JsonObject point(SecurityPrice price)
    {
        var json = new JsonObject();
        json.addProperty("date", price.getDate().toString());
        json.add("value", EntityJson.decimal(price.getValue(), Values.Quote.precision()));
        return json;
    }
}
