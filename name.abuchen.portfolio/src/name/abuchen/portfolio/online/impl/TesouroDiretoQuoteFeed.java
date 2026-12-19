package name.abuchen.portfolio.online.impl;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URISyntaxException;
import java.text.MessageFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import name.abuchen.portfolio.Messages;
import name.abuchen.portfolio.model.Exchange;
import name.abuchen.portfolio.model.LatestSecurityPrice;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.online.QuoteFeed;
import name.abuchen.portfolio.online.QuoteFeedData;
import name.abuchen.portfolio.util.WebAccess;

/**
 * Prices the titles of the Brazilian Tesouro Direto from the public price file
 * of Tesouro Transparente: the morning sell price of each day, or the base price
 * when no sell price was published. A title is named by its ticker symbol, the
 * type as the file writes it and the maturity: {@code Tesouro IPCA+ 2029-05-15}.
 */
public final class TesouroDiretoQuoteFeed implements QuoteFeed
{
    public static final String ID = "TESOURO-DIRETO"; //$NON-NLS-1$

    private static final String URL = "https://www.tesourotransparente.gov.br/ckan/dataset/" //$NON-NLS-1$
                    + "df56aa42-484a-4a59-8184-7676580c81e3/resource/796d2059-14e9-44e3-80c9-2d9e30b405c1/" //$NON-NLS-1$
                    + "download/precotaxatesourodireto.csv"; //$NON-NLS-1$

    private static final DateTimeFormatter FILE_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy"); //$NON-NLS-1$

    /** the file is about 15 MB and changes once a day; one update of many titles downloads it once */
    private static final Duration CACHE_TIME = Duration.ofHours(1);

    /** a title as the file names it, and its price by day */
    /* package */ record Title(String name, TreeMap<LocalDate, BigDecimal> prices)
    {
    }

    private static Map<String, Title> cachedTitles;
    private static Instant cachedAt;

    @Override
    public String getId()
    {
        return ID;
    }

    @Override
    public String getName()
    {
        return Messages.LabelTesouroDireto;
    }

    @Override
    public Optional<LatestSecurityPrice> getLatestQuote(Security security)
    {
        return Optional.empty();
    }

    @Override
    public QuoteFeedData getHistoricalQuotes(Security security, boolean collectRawResponse)
    {
        var key = key(security.getTickerSymbol());
        if (key.isEmpty())
            return QuoteFeedData.withError(new IOException(MessageFormat.format(Messages.MsgTesouroDiretoUnknownTitle,
                            security.getName(), String.valueOf(security.getTickerSymbol()))));

        Map<String, Title> titles;
        try
        {
            titles = titles();
        }
        catch (IOException e)
        {
            return QuoteFeedData.withError(new IOException(
                            MessageFormat.format(Messages.MsgErrorDownloadTesouroDireto, e.getMessage()), e));
        }

        var title = titles.get(key.get());
        if (title == null)
            return QuoteFeedData.withError(new IOException(MessageFormat.format(Messages.MsgTesouroDiretoUnknownTitle,
                            security.getName(), security.getTickerSymbol())));

        var data = new QuoteFeedData();
        title.prices().forEach((date, value) -> data.addPrice(price(date, value)));
        return data;
    }

    @Override
    public QuoteFeedData previewHistoricalQuotes(Security security)
    {
        var data = getHistoricalQuotes(security, false);
        var prices = data.getLatestPrices();
        if (prices.size() <= 100)
            return data;

        var preview = new QuoteFeedData();
        prices.subList(prices.size() - 100, prices.size()).forEach(preview::addPrice);
        return preview;
    }

    /** the titles quoted on the latest day of the file, to choose from */
    @Override
    public List<Exchange> getExchanges(Security subject, List<Exception> errors)
    {
        try
        {
            var titles = titles();
            var latest = titles.values().stream().map(title -> title.prices().lastKey())
                            .max(Comparator.naturalOrder());
            var answer = new ArrayList<Exchange>();
            titles.values().forEach(title -> {
                if (latest.isPresent() && title.prices().lastKey().equals(latest.get()))
                    answer.add(new Exchange(title.name(), title.name()));
            });
            answer.sort(Comparator.comparing(Exchange::getName));
            return answer;
        }
        catch (IOException e)
        {
            errors.add(new IOException(MessageFormat.format(Messages.MsgErrorDownloadTesouroDireto, e.getMessage()),
                            e));
            return List.of();
        }
    }

    private static LatestSecurityPrice price(LocalDate date, BigDecimal value)
    {
        var price = new LatestSecurityPrice();
        price.setDate(date);
        price.setValue(value.setScale(Values.Quote.precision(), RoundingMode.HALF_UP).unscaledValue().longValueExact());
        price.setHigh(LatestSecurityPrice.NOT_AVAILABLE);
        price.setLow(LatestSecurityPrice.NOT_AVAILABLE);
        price.setVolume(LatestSecurityPrice.NOT_AVAILABLE);
        return price;
    }

    /**
     * The title a ticker symbol names, as {@code <type> <yyyy-MM-dd>} with the
     * type in lower case; the maturity may also be written {@code dd/MM/yyyy}.
     */
    /* package */ static Optional<String> key(String tickerSymbol)
    {
        if (tickerSymbol == null)
            return Optional.empty();

        var text = tickerSymbol.trim();
        var space = text.lastIndexOf(' ');
        if (space <= 0)
            return Optional.empty();

        var type = text.substring(0, space).trim();
        var maturity = text.substring(space + 1);
        try
        {
            var date = maturity.contains("/") ? LocalDate.parse(maturity, FILE_DATE) : LocalDate.parse(maturity); //$NON-NLS-1$
            return Optional.of(type.toLowerCase(Locale.ROOT) + " " + date); //$NON-NLS-1$
        }
        catch (DateTimeParseException e)
        {
            return Optional.empty();
        }
    }

    private static synchronized Map<String, Title> titles() throws IOException
    {
        if (cachedTitles != null && cachedAt.plus(CACHE_TIME).isAfter(Instant.now()))
            return cachedTitles;

        try
        {
            cachedTitles = parse(new WebAccess(URL).get());
            cachedAt = Instant.now();
            return cachedTitles;
        }
        catch (URISyntaxException e)
        {
            throw new IOException(e);
        }
    }

    /**
     * Reads the price file into the prices of each title by day, keyed like
     * {@link #key}. Rows that cannot be read are skipped, as the file carries
     * some without prices.
     */
    @SuppressWarnings("nls")
    /* package */ static Map<String, Title> parse(String file) throws IOException
    {
        var lines = file.split("\r?\n");
        if (lines.length == 0)
            throw new IOException("empty file");

        var header = lines[0].replace("\uFEFF", "").split(";", -1);
        var columns = new HashMap<String, Integer>();
        for (int ii = 0; ii < header.length; ii++)
            columns.put(header[ii].trim(), ii);

        var names = List.of("Tipo Titulo", "Data Vencimento", "Data Base", "PU Venda Manha", "PU Base Manha");
        var index = new int[names.size()];
        for (int ii = 0; ii < names.size(); ii++)
        {
            var column = columns.get(names.get(ii));
            if (column == null)
                throw new IOException("missing column " + names.get(ii));
            index[ii] = column;
        }

        var titles = new HashMap<String, Title>();
        for (int ii = 1; ii < lines.length; ii++)
        {
            var fields = lines[ii].split(";", -1);
            if (fields.length <= max(index))
                continue;

            try
            {
                var maturity = LocalDate.parse(fields[index[1]].trim(), FILE_DATE);
                var day = LocalDate.parse(fields[index[2]].trim(), FILE_DATE);
                var price = decimal(fields[index[3]]);
                if (price.signum() <= 0)
                    price = decimal(fields[index[4]]);
                if (price.signum() <= 0)
                    continue;

                var name = fields[index[0]].trim() + " " + maturity;
                titles.computeIfAbsent(name.toLowerCase(Locale.ROOT), k -> new Title(name, new TreeMap<>())).prices()
                                .put(day, price);
            }
            catch (DateTimeParseException | NumberFormatException e)
            {
                // a row without a date or a price is not a quote
            }
        }

        if (titles.isEmpty())
            throw new IOException("no title in the file");
        return titles;
    }

    private static BigDecimal decimal(String text)
    {
        var value = text.trim();
        return value.isEmpty() ? BigDecimal.ZERO : new BigDecimal(value.replace(',', '.'));
    }

    private static int max(int[] values)
    {
        int max = 0;
        for (int value : values)
            max = Math.max(max, value);
        return max;
    }
}
