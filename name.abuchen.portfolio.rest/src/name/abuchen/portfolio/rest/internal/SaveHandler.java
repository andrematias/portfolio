package name.abuchen.portfolio.rest.internal;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonObject;

import name.abuchen.portfolio.rest.spi.OpenFile;

/**
 * Saves an open file. Only when the user allowed it in the preferences: the
 * API otherwise leaves every change for the user to save or discard.
 */
@SuppressWarnings("nls")
public final class SaveHandler
{
    private SaveHandler()
    {
    }

    public static JsonObject save(OpenFile file, boolean allowed)
    {
        if (!allowed)
            throw ApiException.conflict("save-not-allowed", "Saving through the API is not allowed",
                            "the user has to allow it under Preferences > MCP Server & REST API", List.of());

        var json = new JsonObject();
        if (!file.isDirty())
        {
            json.addProperty("saved", false);
            return json;
        }

        try
        {
            file.save();
        }
        catch (IOException e)
        {
            throw new ApiException(500, "save-failed", "The file could not be saved", e.getMessage(), List.of(),
                            Map.of());
        }
        json.addProperty("saved", true);
        return json;
    }
}
