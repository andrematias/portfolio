package name.abuchen.portfolio.rest.internal;

import java.util.ArrayList;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import name.abuchen.portfolio.model.Account;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.money.CurrencyUnit;
import name.abuchen.portfolio.rest.internal.ApiException.FieldError;

public final class AccountsHandler
{
    private static final Set<String> FIELDS = Set.of("name", "currencyCode", "note"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    private AccountsHandler()
    {
    }

    public static JsonElement list(Client client)
    {
        return EntityJson.envelope(client.getAccounts(), EntityJson::toJson);
    }

    public static JsonElement get(Client client, String uuid)
    {
        return EntityJson.toJson(Entities.byUuid(client.getAccounts(), Account::getUUID, uuid));
    }

    /** a cash account in the file's base currency unless another is given */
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
        var currency = Fields.text(body, "currencyCode", false, errors);
        if (currency != null && CurrencyUnit.getInstance(currency) == null)
            errors.add(new FieldError("currencyCode", "unknown-currency", currency + " is not a known currency"));

        if (!errors.isEmpty())
            throw ApiException.validation(errors);

        var account = new Account(name);
        account.setCurrencyCode(currency != null ? currency : client.getBaseCurrency());
        account.setNote(note);
        client.addAccount(account);
        client.markDirty();
        return EntityJson.toJson(account);
    }
}
