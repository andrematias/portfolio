package name.abuchen.portfolio.rest.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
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
import name.abuchen.portfolio.model.AccountTransferEntry;
import name.abuchen.portfolio.model.BuySellEntry;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.model.PortfolioTransaction;
import name.abuchen.portfolio.model.PortfolioTransferEntry;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Transaction;
import name.abuchen.portfolio.money.Money;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.rest.internal.ApiException.FieldError;

/**
 * Lists and creates the transactions of cash accounts and investment accounts.
 * Transfers between two accounts have their own collections; every other kind
 * is created through the account that owns it.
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

    private static final Set<String> CASH_FIELDS = Set.of("type", "date", "amount", "instrument", "shares",
                    "exchangeRate", "note");
    private static final Set<String> TRADE_FIELDS = Set.of("type", "date", "instrument", "shares", "amount", "fees",
                    "taxes", "cashAccount", "exchangeRate", "note");
    private static final Set<String> CASH_TRANSFER_FIELDS = Set.of("from", "to", "date", "amount", "targetAmount",
                    "note");
    private static final Set<String> INVESTMENT_TRANSFER_FIELDS = Set.of("from", "to", "date", "instrument",
                    "shares", "amount", "note");

    /** the other leg of a transfer, for the change log */
    public record Transferred(String sourceName, String targetName, JsonObject entity)
    {
    }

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
        var rate = reader.exchangeRate();

        if (type != null)
        {
            if (type == AccountTransaction.Type.DIVIDENDS && security == null && !reader.has("instrument"))
                reader.error("instrument", "required", "a dividend names the instrument that paid it");
            if (WITHOUT_INSTRUMENT.contains(type) && reader.has("instrument"))
                reader.error("instrument", "invalid-value", "a " + kebab(type) + " has no instrument");
        }
        if (shares != null && security == null && !reader.has("instrument"))
            reader.error("shares", "invalid-value", "shares need an instrument");
        if (rate != null && type != AccountTransaction.Type.DIVIDENDS)
            reader.error("exchangeRate", "invalid-value", "only a dividend is converted");
        reader.currency(security, account, rate);
        reader.throwIfInvalid();

        var transaction = new AccountTransaction();
        transaction.setType(type);
        transaction.setDateTime(date);
        transaction.setMonetaryAmount(Money.of(account.getCurrencyCode(), amount));
        transaction.setSecurity(security);
        if (shares != null)
            transaction.setShares(shares);
        transaction.setNote(reader.note());
        if (rate != null)
            transaction.addUnit(grossValue(amount, account.getCurrencyCode(), security.getCurrencyCode(), rate));

        account.addTransaction(transaction);
        client.markDirty();
        return new Created(account.getName(), EntityJson.toJson(transaction));
    }

    /**
     * The value converted into the instrument's currency at a rate given as
     * units of the account currency per unit of the instrument currency.
     */
    private static Transaction.Unit grossValue(long amount, String accountCurrency, String instrumentCurrency,
                    BigDecimal rate)
    {
        var forex = BigDecimal.valueOf(amount).divide(rate, 0, RoundingMode.HALF_UP).longValue();
        return new Transaction.Unit(Transaction.Unit.Type.GROSS_VALUE, Money.of(accountCurrency, amount),
                        Money.of(instrumentCurrency, forex), rate);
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
        var rate = reader.exchangeRate();
        var delivery = type == PortfolioTransaction.Type.DELIVERY_INBOUND
                        || type == PortfolioTransaction.Type.DELIVERY_OUTBOUND;

        Account account = null;
        if (delivery)
        {
            if (reader.has("cashAccount"))
                reader.error("cashAccount", "invalid-value", "a delivery moves no cash");
            if (rate != null)
                reader.error("exchangeRate", "invalid-value", "a delivery is in the instrument's currency");
            if (security != null && security.getCurrencyCode() == null)
                reader.error("instrument", "invalid-value", "the instrument has no currency");
        }
        else
        {
            account = reader.cashAccount(portfolio);
            reader.currency(security, account, rate);
        }

        long charges = (fees != null ? fees : 0) + (taxes != null ? taxes : 0);
        var pays = type == PortfolioTransaction.Type.BUY || type == PortfolioTransaction.Type.DELIVERY_INBOUND;
        if (pays && amount != null && charges > amount)
            reader.error("amount", "invalid-range", "the amount includes at least the fees and taxes");
        reader.throwIfInvalid();

        var currency = delivery ? security.getCurrencyCode() : account.getCurrencyCode();
        PortfolioTransaction transaction;
        Runnable insert;
        if (delivery)
        {
            transaction = new PortfolioTransaction();
            transaction.setType(type);
            transaction.setDateTime(date);
            transaction.setSecurity(security);
            transaction.setShares(shares);
            transaction.setMonetaryAmount(Money.of(currency, amount));
            transaction.setNote(reader.note());
            insert = () -> portfolio.addTransaction(transaction);
        }
        else
        {
            var entry = new BuySellEntry(portfolio, account);
            entry.setType(type);
            entry.setDate(date);
            entry.setSecurity(security);
            entry.setShares(shares);
            entry.setMonetaryAmount(Money.of(currency, amount));
            entry.setNote(reader.note());
            transaction = entry.getPortfolioTransaction();
            insert = entry::insert;
        }

        if (fees != null && fees > 0)
            transaction.addUnit(new Transaction.Unit(Transaction.Unit.Type.FEE, Money.of(currency, fees)));
        if (taxes != null && taxes > 0)
            transaction.addUnit(new Transaction.Unit(Transaction.Unit.Type.TAX, Money.of(currency, taxes)));
        if (rate != null)
        {
            var gross = pays ? amount - charges : amount + charges;
            transaction.addUnit(grossValue(gross, currency, security.getCurrencyCode(), rate));
        }

        insert.run();
        client.markDirty();
        return new Created(portfolio.getName(), EntityJson.toJson(transaction));
    }

    public static Transferred createCashTransfer(Client client, JsonObject body)
    {
        var reader = new Reader(client, body, CASH_TRANSFER_FIELDS);
        var from = reader.account("from");
        var to = reader.account("to");
        var date = reader.date();
        var amount = reader.amount("amount", true);
        var targetAmount = reader.amount("targetAmount", false);

        if (from != null && from == to)
            reader.error("to", "invalid-value", "a transfer needs two different cash accounts");
        if (from != null && to != null)
        {
            var converts = !from.getCurrencyCode().equals(to.getCurrencyCode());
            if (converts && targetAmount == null && !reader.has("targetAmount"))
                reader.error("targetAmount", "required", "the accounts hold different currencies");
            if (!converts && reader.has("targetAmount"))
                reader.error("targetAmount", "invalid-value", "the accounts hold the same currency");
            if (converts && targetAmount != null && targetAmount == 0)
                reader.error("targetAmount", "invalid-range", "must be greater than zero");
        }
        reader.throwIfInvalid();

        var entry = new AccountTransferEntry(from, to);
        entry.setDate(date);
        entry.setNote(reader.note());
        var source = entry.getSourceTransaction();
        var target = entry.getTargetTransaction();
        source.setMonetaryAmount(Money.of(from.getCurrencyCode(), amount));
        if (targetAmount == null)
        {
            target.setMonetaryAmount(Money.of(to.getCurrencyCode(), amount));
        }
        else
        {
            target.setMonetaryAmount(Money.of(to.getCurrencyCode(), targetAmount));
            var rate = BigDecimal.valueOf(amount).divide(BigDecimal.valueOf(targetAmount), 10, RoundingMode.HALF_UP);
            source.addUnit(new Transaction.Unit(Transaction.Unit.Type.GROSS_VALUE,
                            Money.of(from.getCurrencyCode(), amount), Money.of(to.getCurrencyCode(), targetAmount),
                            rate));
        }
        entry.insert();
        client.markDirty();

        var json = new JsonObject();
        json.add("source", EntityJson.toJson(source));
        json.add("target", EntityJson.toJson(target));
        return new Transferred(from.getName(), to.getName(), json);
    }

    public static Transferred createInvestmentTransfer(Client client, JsonObject body)
    {
        var reader = new Reader(client, body, INVESTMENT_TRANSFER_FIELDS);
        var from = reader.portfolio("from");
        var to = reader.portfolio("to");
        var date = reader.date();
        var security = reader.security(true);
        var shares = reader.shares(true);
        var amount = reader.amount("amount", true);

        if (from != null && from == to)
            reader.error("to", "invalid-value", "a transfer needs two different investment accounts");
        if (security != null && security.getCurrencyCode() == null)
            reader.error("instrument", "invalid-value", "the instrument has no currency");
        reader.throwIfInvalid();

        var entry = new PortfolioTransferEntry(from, to);
        entry.setDate(date);
        entry.setSecurity(security);
        entry.setShares(shares);
        entry.setCurrencyCode(security.getCurrencyCode());
        entry.setAmount(amount);
        entry.setNote(reader.note());
        entry.insert();
        client.markDirty();

        var json = new JsonObject();
        json.add("source", EntityJson.toJson(entry.getSourceTransaction()));
        json.add("target", EntityJson.toJson(entry.getTargetTransaction()));
        return new Transferred(from.getName(), to.getName(), json);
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
            if (type == null || type == PortfolioTransaction.Type.TRANSFER_IN
                            || type == PortfolioTransaction.Type.TRANSFER_OUT)
            {
                error("type", "invalid-value", "must be buy, sell, delivery-inbound or delivery-outbound");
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

        /** a foreign instrument needs the rate, and a domestic one must not have one */
        void currency(Security security, Account account, BigDecimal rate)
        {
            if (security == null || account == null || security.getCurrencyCode() == null)
                return;
            var foreign = !security.getCurrencyCode().equals(account.getCurrencyCode());
            if (foreign && rate == null && !has("exchangeRate"))
                errors.add(new FieldError("instrument", "currency-mismatch", "the instrument trades in "
                                + security.getCurrencyCode() + " but the cash account holds "
                                + account.getCurrencyCode() + "; give the exchangeRate"));
            if (!foreign && has("exchangeRate"))
                error("exchangeRate", "invalid-value", "the instrument trades in the currency of the cash account");
        }

        BigDecimal exchangeRate()
        {
            var value = number("exchangeRate", false);
            if (value != null && value.signum() <= 0)
            {
                error("exchangeRate", "invalid-range", "must be greater than zero");
                return null;
            }
            return value;
        }

        Account account(String field)
        {
            var value = string(field, true);
            if (value == null)
                return null;
            var match = client.getAccounts().stream().filter(a -> a.getUUID().equals(value)).findFirst();
            if (match.isEmpty())
                error(field, "invalid-value", "no cash account with this uuid");
            return match.orElse(null);
        }

        Portfolio portfolio(String field)
        {
            var value = string(field, true);
            if (value == null)
                return null;
            var match = client.getPortfolios().stream().filter(p -> p.getUUID().equals(value)).findFirst();
            if (match.isEmpty())
                error(field, "invalid-value", "no investment account with this uuid");
            return match.orElse(null);
        }

        String note()
        {
            return string("note", false);
        }
    }
}
