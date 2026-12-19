package name.abuchen.portfolio.snapshot.tax;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.model.PortfolioTransaction;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.model.Transaction.Unit;
import name.abuchen.portfolio.money.CurrencyConverter;
import name.abuchen.portfolio.money.Values;

/**
 * Monthly assessment of the Brazilian income tax on capital gains (IRPF): sales
 * at average cost, day trades, monthly exemptions, loss carry-forward,
 * withholding and DARF. Only securities assigned to the taxonomy built from
 * the {@link #TAXONOMY_KEY} template enter the assessment; the key of their
 * classification is their tax group.
 */
@SuppressWarnings("nls")
public final class BrazilianIncomeTax
{
    public static final String TAXONOMY_KEY = "br-income-tax";

    public static final String STOCKS = "acoes_br";
    public static final String REIT = "fii";
    public static final String CRYPTO = "cripto";
    public static final String DAY_TRADE = "day_trade";

    public static final String DARF_EXCHANGE = "6015";
    public static final String DARF_CRYPTO = "4600";

    private static final MathContext MC = MathContext.DECIMAL64;
    private static final BigDecimal QTY_EPSILON = new BigDecimal("0.00000001");
    private static final BigDecimal COMMON_WITHHOLDING = new BigDecimal("0.00005");
    private static final BigDecimal DAY_TRADE_WITHHOLDING = new BigDecimal("0.01");
    private static final BigDecimal MIN_WITHHOLDING = BigDecimal.ONE;
    private static final BigDecimal MIN_DARF = BigDecimal.TEN;

    public record Rule(BigDecimal monthlyExemption, BigDecimal rate)
    {
    }

    public static final Map<String, Rule> DEFAULT_RULES = Map.of( //
                    CRYPTO, new Rule(new BigDecimal(35000), new BigDecimal("0.15")), //
                    STOCKS, new Rule(new BigDecimal(20000), new BigDecimal("0.15")), //
                    REIT, new Rule(BigDecimal.ZERO, new BigDecimal("0.20")), //
                    DAY_TRADE, new Rule(BigDecimal.ZERO, new BigDecimal("0.20")));

    /** A purchase, sale or removal. Charges are fees plus taxes. */
    public record Trade(LocalDateTime date, Security security, String group, Kind kind, BigDecimal qty,
                    BigDecimal gross, BigDecimal charges)
    {
        public enum Kind
        {
            BUY, SELL, REMOVE
        }
    }

    /** A sale at the tax average cost, split into its common and day trade parts. */
    public record Sale(LocalDateTime date, Security security, String group, BigDecimal qty, BigDecimal gross,
                    BigDecimal net, BigDecimal basis, BigDecimal gain, BigDecimal dayTradeQty,
                    BigDecimal dayTradeGross, BigDecimal dayTradeGain)
    {
        BigDecimal commonQty()
        {
            return qty.subtract(dayTradeQty);
        }

        BigDecimal commonGross()
        {
            return gross.subtract(dayTradeGross);
        }

        BigDecimal commonGain()
        {
            return gain.subtract(dayTradeGain);
        }
    }

    /** The assessment of one tax group in one month. */
    public record Result(YearMonth month, String group, int count, BigDecimal sales, BigDecimal gain,
                    BigDecimal limit, boolean hasRule, boolean exceeded, BigDecimal lossUsed, BigDecimal lossBalance,
                    BigDecimal taxable, BigDecimal estimatedTax, LocalDate dueDate)
    {
    }

    /**
     * The monthly payment of the groups sharing a DARF code. The code is empty
     * for groups without a known code; the label then is the group.
     */
    public record Darf(YearMonth month, String code, String label, BigDecimal tax, BigDecimal withheld,
                    BigDecimal deducted, BigDecimal carried, BigDecimal payable, LocalDate dueDate)
    {
    }

    /** Results newest first, DARFs oldest first. */
    public record Assessment(List<Result> results, List<Darf> darfs)
    {
    }

    private BrazilianIncomeTax()
    {
    }

    public static Optional<Taxonomy> findTaxonomy(Client client)
    {
        return client.getTaxonomies().stream().filter(t -> TAXONOMY_KEY.equals(t.getRoot().getKey())).findFirst();
    }


    /**
     * Collects purchases, sales and deliveries of the securities assigned to
     * the tax taxonomy, from the included portfolios, in date order and in the
     * converter's currency. A transfer from a portfolio left out enters as a
     * purchase at the transferred amount; a transfer to one leaves as a removal.
     */
    public static List<Trade> trades(Client client, Taxonomy taxonomy, Predicate<Portfolio> included,
                    CurrencyConverter converter)
    {
        Map<Security, Optional<String>> groups = new HashMap<>();

        List<Trade> trades = new ArrayList<>();
        for (Portfolio portfolio : client.getPortfolios())
        {
            if (!included.test(portfolio))
                continue;

            for (PortfolioTransaction tx : portfolio.getTransactions())
            {
                boolean crossesOut = tx.getCrossEntry() != null
                                && tx.getCrossEntry().getCrossOwner(tx) instanceof Portfolio other
                                && !included.test(other);
                Trade.Kind kind = switch (tx.getType())
                {
                    case BUY, DELIVERY_INBOUND -> Trade.Kind.BUY;
                    case SELL -> Trade.Kind.SELL;
                    case DELIVERY_OUTBOUND -> Trade.Kind.REMOVE;
                    case TRANSFER_IN -> crossesOut ? Trade.Kind.BUY : null;
                    case TRANSFER_OUT -> crossesOut ? Trade.Kind.REMOVE : null;
                };
                if (kind == null)
                    continue;

                Security security = tx.getSecurity();
                Optional<String> group = groups.computeIfAbsent(security, s -> taxonomy.getClassifications(s)
                                .stream().findFirst().map(Classification::getKey));
                if (group.isEmpty())
                    continue;

                BigDecimal qty = BigDecimal.valueOf(tx.getShares()).movePointLeft(Values.Share.precision());
                BigDecimal gross = amount(tx.getGrossValue(converter).getAmount());
                BigDecimal charges = amount(tx.getUnitSum(Unit.Type.FEE, converter).getAmount()
                                + tx.getUnitSum(Unit.Type.TAX, converter).getAmount());
                trades.add(new Trade(tx.getDateTime(), security, group.get(), kind, qty, gross, charges));
            }
        }
        trades.sort(Comparator.comparing(Trade::date));
        return trades;
    }

    private static BigDecimal amount(long value)
    {
        return BigDecimal.valueOf(value).movePointLeft(Values.Amount.precision());
    }

    private static final class Holding
    {
        BigDecimal qty = BigDecimal.ZERO;
        BigDecimal cost = BigDecimal.ZERO;

        void buy(BigDecimal q, BigDecimal c)
        {
            qty = qty.add(q);
            cost = cost.add(c);
        }

        /** Removes qty from the position and returns its cost basis. */
        BigDecimal sell(BigDecimal q)
        {
            if (qty.signum() <= 0)
                return BigDecimal.ZERO;
            if (qty.subtract(q).abs().compareTo(QTY_EPSILON) <= 0 || q.compareTo(qty) > 0)
            {
                BigDecimal basis = cost;
                qty = BigDecimal.ZERO;
                cost = BigDecimal.ZERO;
                return basis;
            }
            BigDecimal basis = cost.multiply(q).divide(qty, MC);
            qty = qty.subtract(q);
            cost = cost.subtract(basis);
            return basis;
        }
    }

    /** Replays trades, already in date order, at one average cost per security. */
    public static List<Sale> sales(List<Trade> trades)
    {
        Map<Security, Holding> positions = new HashMap<>();
        List<Sale> out = new ArrayList<>();

        int start = 0;
        while (start < trades.size())
        {
            LocalDate day = trades.get(start).date().toLocalDate();
            int end = start;
            while (end < trades.size() && trades.get(end).date().toLocalDate().equals(day))
                end++;

            Map<Security, List<Trade>> bySecurity = new LinkedHashMap<>();
            for (Trade t : trades.subList(start, end))
                bySecurity.computeIfAbsent(t.security(), s -> new ArrayList<>()).add(t);

            for (var entry : bySecurity.entrySet())
            {
                Holding h = positions.computeIfAbsent(entry.getKey(), s -> new Holding());
                List<Trade> ts = entry.getValue();
                if (STOCKS.equals(ts.get(0).group()) && hasBothSides(ts))
                {
                    out.addAll(dayTrade(h, ts));
                    continue;
                }
                for (Trade t : ts)
                {
                    switch (t.kind())
                    {
                        case BUY -> h.buy(t.qty(), t.gross().add(t.charges()));
                        case REMOVE -> h.sell(t.qty());
                        case SELL -> {
                            BigDecimal net = t.gross().subtract(t.charges());
                            BigDecimal basis = h.sell(t.qty());
                            out.add(new Sale(t.date(), t.security(), t.group(), t.qty(), t.gross(), net, basis,
                                            net.subtract(basis), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
                        }
                    }
                }
            }
            start = end;
        }
        return out;
    }

    private static boolean hasBothSides(List<Trade> ts)
    {
        return ts.stream().anyMatch(t -> t.kind() == Trade.Kind.BUY)
                        && ts.stream().anyMatch(t -> t.kind() == Trade.Kind.SELL);
    }

    /** Matches the day's purchases and sales of one security and books the remainder at average cost. */
    private static List<Sale> dayTrade(Holding h, List<Trade> ts)
    {
        BigDecimal buyQty = BigDecimal.ZERO;
        BigDecimal buyCost = BigDecimal.ZERO;
        BigDecimal sellQty = BigDecimal.ZERO;
        for (Trade t : ts)
        {
            switch (t.kind())
            {
                case SELL -> sellQty = sellQty.add(t.qty());
                case BUY -> {
                    buyQty = buyQty.add(t.qty());
                    buyCost = buyCost.add(t.gross()).add(t.charges());
                }
                case REMOVE -> h.sell(t.qty());
            }
        }
        BigDecimal dtQty = buyQty.min(sellQty);
        BigDecimal unitCost = buyCost.divide(buyQty, MC);
        BigDecimal rest = buyQty.subtract(dtQty);
        if (rest.signum() > 0)
            h.buy(rest, buyCost.subtract(unitCost.multiply(dtQty)));

        List<Sale> out = new ArrayList<>();
        for (Trade t : ts)
        {
            if (t.kind() != Trade.Kind.SELL)
                continue;
            BigDecimal net = t.gross().subtract(t.charges());
            BigDecimal dq = t.qty().multiply(dtQty).divide(sellQty, MC);
            if (t.qty().subtract(dq).abs().compareTo(QTY_EPSILON) <= 0)
                dq = t.qty();
            BigDecimal dtBasis = unitCost.multiply(dq);
            BigDecimal dtNet = net.multiply(dtQty).divide(sellQty, MC);
            BigDecimal basis = dtBasis.add(h.sell(t.qty().subtract(dq)));
            out.add(new Sale(t.date(), t.security(), t.group(), t.qty(), t.gross(), net, basis, net.subtract(basis),
                            dq, t.gross().multiply(dtQty).divide(sellQty, MC), dtNet.subtract(dtBasis)));
        }
        return out;
    }

    /** Exchange groups carry losses forward and have withholding. */
    public static boolean isExchange(String group)
    {
        return STOCKS.equals(group) || REIT.equals(group) || DAY_TRADE.equals(group);
    }

    private static String darfKey(String group)
    {
        if (isExchange(group))
            return DARF_EXCHANGE;
        if (CRYPTO.equals(group))
            return DARF_CRYPTO;
        return group;
    }

    private static final class MonthGroup
    {
        int count;
        BigDecimal sales = BigDecimal.ZERO;
        BigDecimal gain = BigDecimal.ZERO;
    }

    /** Groups sales by month and tax group and applies exemptions, carried losses, withholding and the DARF minimum. */
    public static Assessment assess(List<Sale> sales, Map<String, Rule> rules)
    {
        Map<YearMonth, Map<String, MonthGroup>> groups = new TreeMap<>();
        Map<LocalDate, BigDecimal> commonByDay = new HashMap<>();
        Map<LocalDate, BigDecimal> dayTradeByDay = new HashMap<>();

        for (Sale s : sales)
        {
            YearMonth month = YearMonth.from(s.date());
            LocalDate day = s.date().toLocalDate();
            if (s.dayTradeQty().signum() > 0)
            {
                add(groups, month, DAY_TRADE, s.dayTradeGross(), s.dayTradeGain());
                dayTradeByDay.merge(day, s.dayTradeGain(), BigDecimal::add);
            }
            if (s.commonQty().signum() > 0)
            {
                add(groups, month, s.group(), s.commonGross(), s.commonGain());
                if (isExchange(s.group()))
                    commonByDay.merge(day, s.commonGross(), BigDecimal::add);
            }
        }

        Map<YearMonth, BigDecimal> withheld = new HashMap<>();
        commonByDay.forEach((day, gross) -> {
            BigDecimal w = round(gross.multiply(COMMON_WITHHOLDING));
            if (w.compareTo(MIN_WITHHOLDING) > 0)
                withheld.merge(YearMonth.from(day), w, BigDecimal::add);
        });
        dayTradeByDay.forEach((day, gain) -> {
            if (gain.signum() > 0)
                withheld.merge(YearMonth.from(day), round(gain.multiply(DAY_TRADE_WITHHOLDING)), BigDecimal::add);
        });

        List<Result> results = new ArrayList<>();
        List<Darf> darfs = new ArrayList<>();
        Map<String, BigDecimal> losses = new HashMap<>();
        Map<String, BigDecimal> carried = new HashMap<>();
        BigDecimal credit = BigDecimal.ZERO;

        for (var monthEntry : groups.entrySet())
        {
            YearMonth month = monthEntry.getKey();
            LocalDate due = dueDate(month);

            Map<String, BigDecimal> taxes = new TreeMap<>();
            for (String g : new TreeSet<>(monthEntry.getValue().keySet()))
            {
                Result r = assessGroup(month, g, monthEntry.getValue().get(g), rules, losses, due);
                results.add(r);
                if (r.hasRule())
                    taxes.merge(darfKey(g), r.estimatedTax(), BigDecimal::add);
            }
            BigDecimal monthWithheld = withheld.getOrDefault(month, BigDecimal.ZERO);
            if (monthWithheld.signum() > 0)
                taxes.putIfAbsent(DARF_EXCHANGE, BigDecimal.ZERO);

            for (var taxEntry : taxes.entrySet())
            {
                String key = taxEntry.getKey();
                BigDecimal tax = taxEntry.getValue();
                BigDecimal w = BigDecimal.ZERO;
                BigDecimal deducted = BigDecimal.ZERO;
                if (DARF_EXCHANGE.equals(key))
                {
                    w = monthWithheld;
                    credit = credit.add(w);
                    deducted = credit.min(tax);
                    credit = credit.subtract(deducted);
                }
                BigDecimal carriedIn = carried.getOrDefault(key, BigDecimal.ZERO);
                BigDecimal total = tax.subtract(deducted).add(carriedIn);
                BigDecimal payable = BigDecimal.ZERO;
                if (total.compareTo(MIN_DARF) < 0)
                {
                    carried.put(key, total);
                }
                else
                {
                    payable = total;
                    carried.put(key, BigDecimal.ZERO);
                }
                if (tax.signum() > 0 || w.signum() > 0)
                {
                    boolean known = DARF_EXCHANGE.equals(key) || DARF_CRYPTO.equals(key);
                    String label = DARF_EXCHANGE.equals(key) ? "bolsa" : DARF_CRYPTO.equals(key) ? CRYPTO : key;
                    darfs.add(new Darf(month, known ? key : "", label, tax, w, deducted, carriedIn, payable, due));
                }
            }
        }

        results.sort(Comparator.comparing(Result::month).reversed().thenComparing(Result::group));
        return new Assessment(results, darfs);
    }

    private static void add(Map<YearMonth, Map<String, MonthGroup>> groups, YearMonth month, String group,
                    BigDecimal gross, BigDecimal gain)
    {
        MonthGroup mg = groups.computeIfAbsent(month, m -> new HashMap<>()).computeIfAbsent(group,
                        g -> new MonthGroup());
        mg.count++;
        mg.sales = mg.sales.add(gross);
        mg.gain = mg.gain.add(gain);
    }

    private static Result assessGroup(YearMonth month, String g, MonthGroup mg, Map<String, Rule> rules,
                    Map<String, BigDecimal> losses, LocalDate due)
    {
        Rule rule = DAY_TRADE.equals(g) ? DEFAULT_RULES.get(DAY_TRADE) : rules.get(g);
        if (rule == null)
            return new Result(month, g, mg.count, mg.sales, mg.gain, BigDecimal.ZERO, false, false, BigDecimal.ZERO,
                            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, due);

        boolean exceeded = mg.sales.compareTo(rule.monthlyExemption()) > 0;
        boolean carries = isExchange(g);
        BigDecimal loss = losses.getOrDefault(g, BigDecimal.ZERO);
        BigDecimal lossUsed = BigDecimal.ZERO;
        BigDecimal taxable = BigDecimal.ZERO;
        BigDecimal tax = BigDecimal.ZERO;

        if (mg.gain.signum() < 0 && carries)
        {
            loss = loss.add(mg.gain.negate());
        }
        else if (mg.gain.signum() > 0 && exceeded)
        {
            taxable = mg.gain;
            if (carries)
            {
                lossUsed = loss.min(mg.gain);
                loss = loss.subtract(lossUsed);
                taxable = mg.gain.subtract(lossUsed);
            }
            tax = round(taxable.multiply(rule.rate()));
        }
        if (carries)
            losses.put(g, loss);

        return new Result(month, g, mg.count, mg.sales, mg.gain, rule.monthlyExemption(), true, exceeded, lossUsed,
                        carries ? loss : BigDecimal.ZERO, taxable, tax, due);
    }

    private static BigDecimal round(BigDecimal value)
    {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    /** The last weekday of the month after the given month. */
    public static LocalDate dueDate(YearMonth month)
    {
        LocalDate d = month.plusMonths(1).atEndOfMonth();
        while (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY)
            d = d.minusDays(1);
        return d;
    }
}
