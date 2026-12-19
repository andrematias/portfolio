package name.abuchen.portfolio.rest.internal;

import java.util.List;

import com.google.gson.JsonObject;

import name.abuchen.portfolio.rest.internal.ApiException.FieldError;

/** Reads the plain text fields of a request body, collecting what is wrong. */
@SuppressWarnings("nls")
/* package */ final class Fields
{
    private Fields()
    {
    }

    /** null when absent or invalid; a required field must not be blank */
    static String text(JsonObject body, String field, boolean required, List<FieldError> errors)
    {
        var value = body.get(field);
        if (value == null || value.isJsonNull())
        {
            if (required)
                errors.add(new FieldError(field, "required", "required"));
            return null;
        }
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
        {
            errors.add(new FieldError(field, "invalid-type", "must be a string"));
            return null;
        }
        if (required && value.getAsString().isBlank())
        {
            errors.add(new FieldError(field, "required", "must not be blank"));
            return null;
        }
        return value.getAsString();
    }
}
