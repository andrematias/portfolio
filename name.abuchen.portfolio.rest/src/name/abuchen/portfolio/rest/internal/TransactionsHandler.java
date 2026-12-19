package name.abuchen.portfolio.rest.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import name.abuchen.portfolio.model.Account;
import name.abuchen.portfolio.model.AccountTransaction;
import name.abuchen.portfolio.model.BuySellEntry;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.model.PortfolioTransaction;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Transaction;
import name.abuchen.portfolio.money.Money;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.rest.internal.ApiException.FieldError;

/**
 * Lists and creates the transactions of cash accounts and investment accounts.
 * Only the kinds that touch one account, plus buy and sell, can be created:
 * transfers and deliveries pair two owners and are left to the application.
 * Amounts are magnitudes; the type carries the direction.
 */
@SuppressWarnings("nls")
public final class TransactionsHandler
{
    /** what a created transaction was added to, for the change log */
    public record Created(String ownerName, JsonObject entity)
    {
    }

    private static final Set<AccountTransaction.Type> CASH_TYPES = Set.of(AccountTransaction.Type.DEPOSIT,
                    AccountTransaction.Type.REMOVAL, AccountTransaction.Type.INTEREST,
                    AccountTransaction.Type.INTEREST_CHARGE, AccountTransaction.Type.DIVIDENDS,
                    AccountTransaction.Type.FEES, AccountTransaction.Type.FEES_REFUND, AccountTransaction.Type.TAXES,
                    AccountTransaction.Type.TAX_REFUND);

    private static final Set<AccountTransaction.Type> WITHOUT_INSTRUMENT = Set.of(AccountTransaction.Type.DEPOSIT,
                    AccountTransaction.Type.REMOVAL);

    private static final Set<String> CASH_FIELDS = Set.of("type", "date", "amount", "instrument", "shares", "note");
    private static final Set<String> TRADE_FIELDS = Set.of("type", "date", "instrument", "shares", "amount", "fees",
                    "taxes", "cashAccount", "note");

    private TransactionsHandler()
    {
    }

    public static JsonElement listCash(Client client, String uuid)
    {
        var account = Entities.byUuid(client.getAccounts(), Account::getUUID, uuid);
        return EntityJson.envelope(sorted(account.getTransactions()), EntityJson::toJson);
    }

    public static JsonElement listInvestment(Client client, String uuid)
    {
        var portfolio = Entities.byUuid(client.getPortfolios(), Portfolio::getUUID, uuid);
        return EntityJson.envelope(sorted(portfolio.getTransactions()), EntityJson::toJson);
    }

    private static <T extends Transaction> List<T> sorted(List<T> transactions)
    {
        return transactions.stream()
                        .sorted(Comparator.comparing(Transaction::getDateTime).thenComparing(Transaction::getUUID))
                        .toList();
    }

    public static Created createCash(Client client, String uuid, JsonObject body)
    {
        var account = Entities.byUuid(client.getAccounts(), Account::getUUID, uuid);
        var reader = new Reader(client, body, CASH_FIELDS);

        var type = reader.cashType();
        var date = reader.date();
        var amount = reader.amount("amount", true);
        var security = reader.security(false);
        var shares = reader.shares(false);

        if (type != null)
        {
            if (type == AccountTransaction.Type.DIVIDENDS && security == null && !reader.has("instrument"))
                reader.error("instrument", "required", "a dividend names the instrument that paid it");
            if (WITHOUT_INSTRUMENT.contains(type) && reader.has("instrument"))
                reader.error("instrument", "invalid-value", "a " + kebab(type) + " has no instrument");
        }
        if (shares != null && security == null && !reader.has("instrument"))
            reader.error("shares", "invalid-value", "shares need an instrument");
        reader.sameCurrency(security, account, "instrument");
        reader.throwIfInvalid();

        var transaction = new AccountTransaction();
        transaction.setType(type);
        transaction.setDateTime(date);
        transaction.setMonetaryAmount(Money.of(account.getCurrencyCode(), amount));
        transaction.setSecurity(security);
        if (shares != null)
            transaction.setShares(shares);
        transaction.setNote(reader.note());

        account.addTransaction(transaction);
        client.markDirty();
        return new Created(account.getName(), EntityJson.toJson(transaction));
    }

    public static Created createTrade(Client client, String uuid, JsonObject body)
    {
        var portfolio = Entities.byUuid(client.getPortfolios(), Portfolio::getUUID, uuid);
        var reader = new Reader(client, body, TRADE_FIELDS);

        var type = reader.tradeType();
        var date = reader.date();
        var security = reader.security(true);
        var shares = reader.shares(true);
        var amount = reader.amount("amount", true);
        var fees = reader.amount("fees", false);
        var taxes = reader.amount("taxes", false);
        var account = reader.cashAccount(portfolio);

        long charges = (fees != null ? fees : 0) + (taxes != null ? taxes : 0);
        if (type == PortfolioTransaction.Type.BUY && amount != null && charges > amount)
            reader.error("amount", "invalid-range", "a buy pays at least its fees and taxes");
        reader.sameCurrency(security, account, "instrument");
        reader.throwIfInvalid();

        var currency = account.getCurrencyCode();
        var entry = new BuySellEntry(portfolio, account);
        entry.setType(type);
        entry.setDate(date);
        entry.setSecurity(security);
        entry.setShares(shares);
        entry.setMonetaryAmount(Money.of(currency, amount));
        entry.setNote(reader.note());

        var transaction = entry.getPortfolioTransaction();
        if (fees != null && fees > 0)
            transaction.addUnit(new Transaction.Unit(Transaction.Unit.Type.FEE, Money.of(currency, fees)));
        if (taxes != null && taxes > 0)
            transaction.addUnit(new Transaction.Unit(Transaction.Unit.Type.TAX, Money.of(currency, taxes)));

        entry.insert();
        client.markDirty();
        return new Created(portfolio.getName(), EntityJson.toJson(transaction));
    }

    /** returns the name of the account the transaction was deleted from */
    public static String deleteCash(Client client, String uuid, String transactionUuid)
    {
        var account = Entities.byUuid(client.getAccounts(), Account::getUUID, uuid);
        var transaction = Entities.byUuid(account.getTransactions(), Transaction::getUUID, transactionUuid);
        // removes the other side of a buy, sell or transfer as well
        account.deleteTransaction(transaction, client);
        client.markDirty();
        return account.getName();
    }

    /** returns the name of the investment account the transaction was deleted from */
    public static String deleteInvestment(Client client, String uuid, String transactionUuid)
    {
        var portfolio = Entities.byUuid(client.getPortfolios(), Portfolio::getUUID, uuid);
        var transaction = Entities.byUuid(portfolio.getTransactions(), Transaction::getUUID, transactionUuid);
        portfolio.deleteTransaction(transaction, client);
        client.markDirty();
        return portfolio.getName();
    }

    /* package */ static String kebab(Enum<?> type)
    {
        return type.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private static <E extends Enum<E>> E fromKebab(Class<E> type, String value)
    {
        if (!value.equals(value.toLowerCase(Locale.ROOT)))
            return null;
        try
        {
            return Enum.valueOf(type, value.toUpperCase(Locale.ROOT).replace('-', '_'));
        }
        catch (IllegalArgumentException e)
        {
            return null;
        }
    }

    /** Reads the body and collects every violation, so one round-trip names them all. */
    private static final class Reader
    {
        private final Client client;
        private final JsonObject body;
        private final List<FieldError> errors = new ArrayList<>();

        Reader(Client client, JsonObject body, Set<String> fields)
        {
            this.client = client;
            this.body = body;
            for (var field : body.keySet())
            {
                if (!fields.contains(field))
                    error(field, "unknown-field", "unknown or not writable field");
            }
        }

        boolean has(String field)
        {
            return body.has(field) && !body.get(field).isJsonNull();
        }

        void error(String field, String code, String message)
        {
            errors.add(new FieldError(field, code, message));
        }

        void throwIfInvalid()
        {
            if (!errors.isEmpty())
                throw ApiException.validation(errors);
        }

        private String string(String field, boolean required)
        {
            if (!has(field))
            {
                if (required)
                    error(field, "required", "required");
                return null;
            }
            var value = body.get(field);
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            {
                error(field, "invalid-type", "must be a string");
                return null;
            }
            return value.getAsString();
        }

        AccountTransaction.Type cashType()
        {
            var value = string("type", true);
            if (value == null)
                return null;
            var type = fromKebab(AccountTransaction.Type.class, value);
            if (type == null || !CASH_TYPES.contains(type))
            {
                error("type", "invalid-value", "must be one of deposit, removal, interest, interest-charge, "
                                + "dividends, fees, fees-refund, taxes, tax-refund");
                return null;
            }
            return type;
        }

        PortfolioTransaction.Type tradeType()
        {
            var value = string("type", true);
            if (value == null)
                return null;
            var type = fromKebab(PortfolioTransaction.Type.class, value);
            if (type != PortfolioTransaction.Type.BUY && type != PortfolioTransaction.Type.SELL)
            {
                error("type", "invalid-value", "must be buy or sell");
                return null;
            }
            return type;
        }

        LocalDateTime date()
        {
            var value = string("date", true);
            if (value == null)
                return null;
            try
            {
                return value.length() == 10 ? LocalDate.parse(value).atStartOfDay() : LocalDateTime.parse(value);
            }
            catch (DateTimeParseException e)
            {
                error("date", "invalid-value", "must be YYYY-MM-DD or YYYY-MM-DDTHH:MM:SS");
                return null;
            }
        }

        private BigDecimal number(String field, boolean required)
        {
            if (!has(field))
            {
                if (required)
                    error(field, "required", "required");
                return null;
            }
            var value = body.get(field);
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            {
                error(field, "invalid-type", "must be a number");
                return null;
            }
            return value.getAsBigDecimal();
        }

        private Long fixed(String field, boolean required, int precision, boolean zeroAllowed)
        {
            var value = number(field, required);
            if (value == null)
                return null;
            if (value.signum() < 0 || (!zeroAllowed && value.signum() == 0))
            {
                error(field, "invalid-range", zeroAllowed ? "must not be negative" : "must be greater than zero");
                return null;
            }
            try
            {
                return value.movePointRight(precision).longValueExact();
            }
            catch (ArithmeticException e)
            {
                error(field, "invalid-value", "at most " + precision + " decimal places");
                return null;
            }
        }

        Long amount(String field, boolean required)
        {
            return fixed(field, required, Values.Amount.precision(), !required);
        }

        Long shares(boolean required)
        {
            return fixed("shares", required, Values.Share.precision(), false);
        }

        Security security(boolean required)
        {
            var value = string("instrument", required);
            if (value == null)
                return null;
            var match = client.getSecurities().stream().filter(s -> s.getUUID().equals(value)).findFirst();
            if (match.isEmpty())
                error("instrument", "invalid-value", "no instrument with this uuid");
            return match.orElse(null);
        }

        Account cashAccount(Portfolio portfolio)
        {
            var value = string("cashAccount", false);
            if (value == null)
            {
                if (portfolio.getReferenceAccount() == null)
                    error("cashAccount", "required", "the investment account has no reference cash account");
                return portfolio.getReferenceAccount();
            }
            var match = client.getAccounts().stream().filter(a -> a.getUUID().equals(value)).findFirst();
            if (match.isEmpty())
                error("cashAccount", "invalid-value", "no cash account with this uuid");
            return match.orElse(null);
        }

        void sameCurrency(Security security, Account account, String field)
        {
            if (security != null && account != null && security.getCurrencyCode() != null
                            && !security.getCurrencyCode().equals(account.getCurrencyCode()))
                errors.add(new FieldError(field, "currency-mismatch", "the instrument trades in "
                                + security.getCurrencyCode() + " but the cash account holds "
                                + account.getCurrencyCode()));
        }

        String note()
        {
            return string("note", false);
        }
    }
}
