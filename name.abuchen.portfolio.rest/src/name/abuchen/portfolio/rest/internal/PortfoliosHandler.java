package name.abuchen.portfolio.rest.internal;

import java.util.ArrayList;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import name.abuchen.portfolio.model.Account;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.rest.internal.ApiException.FieldError;

public final class PortfoliosHandler
{
    private static final Set<String> FIELDS = Set.of("name", "referenceCashAccount", "note"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    private PortfoliosHandler()
    {
    }

    public static JsonElement list(Client client)
    {
        return EntityJson.envelope(client.getPortfolios(), EntityJson::toJson);
    }

    public static JsonElement get(Client client, String uuid)
    {
        return EntityJson.toJson(Entities.byUuid(client.getPortfolios(), Portfolio::getUUID, uuid));
    }

    /** an investment account needs the cash account its buys and sells settle in, as in the application */
    @SuppressWarnings("nls")
    public static JsonObject create(Client client, JsonObject body)
    {
        var errors = new ArrayList<FieldError>();
        for (var field : body.keySet())
        {
            if (!FIELDS.contains(field))
                errors.add(new FieldError(field, "unknown-field", "unknown or not writable field"));
        }

        var name = Fields.text(body, "name", true, errors);
        var note = Fields.text(body, "note", false, errors);
        var reference = Fields.text(body, "referenceCashAccount", true, errors);
        Account account = null;
        if (reference != null)
        {
            account = client.getAccounts().stream().filter(a -> a.getUUID().equals(reference)).findFirst()
                            .orElse(null);
            if (account == null)
                errors.add(new FieldError("referenceCashAccount", "invalid-value", "no cash account with this uuid"));
        }

        if (!errors.isEmpty())
            throw ApiException.validation(errors);

        var portfolio = new Portfolio(name);
        portfolio.setReferenceAccount(account);
        portfolio.setNote(note);
        client.addPortfolio(portfolio);
        client.markDirty();
        return EntityJson.toJson(portfolio);
    }
}
