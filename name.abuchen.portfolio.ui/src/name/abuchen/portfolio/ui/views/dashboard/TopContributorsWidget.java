package name.abuchen.portfolio.ui.views.dashboard;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import name.abuchen.portfolio.model.Dashboard;
import name.abuchen.portfolio.model.Dashboard.Widget;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.money.Money;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.snapshot.ClientPerformanceSnapshot;
import name.abuchen.portfolio.snapshot.ClientPerformanceSnapshot.CategoryType;
import name.abuchen.portfolio.snapshot.ClientPerformanceSnapshot.Position;
import name.abuchen.portfolio.snapshot.PerformanceIndex;
import name.abuchen.portfolio.ui.Messages;
import name.abuchen.portfolio.util.TextUtil;

public class TopContributorsWidget extends AbstractTopContributorsWidget<ClientPerformanceSnapshot>
{
    enum ContributorsLayout
    {
        ONLY_SECURITIES(Messages.SecurityListFilterOnlySecurities);

        private String label;

        private ContributorsLayout(String label)
        {
            this.label = label;
        }

        @Override
        public String toString()
        {
            return label;
        }
    }

    static class ContributorsLayoutConfig extends EnumBasedConfig<ContributorsLayout>
    {
        public ContributorsLayoutConfig(WidgetDelegate<?> delegate)
        {
            super(delegate, Messages.LabelLayout, ContributorsLayout.class, Dashboard.Config.LAYOUT, Policy.MULTIPLE);
        }
    }

    enum CapitalGains
    {
        UNREALIZED(Messages.ColumnUnrealizedCapitalGains), //
        REALIZED(Messages.ColumnRealizedCapitalGains);

        private String label;

        private CapitalGains(String label)
        {
            this.label = label;
        }

        @Override
        public String toString()
        {
            return label;
        }
    }

    /** nothing selected shows both, as the widget did before it had this setting */
    static class CapitalGainsConfig extends EnumBasedConfig<CapitalGains>
    {
        public CapitalGainsConfig(WidgetDelegate<?> delegate)
        {
            super(delegate, Messages.LabelCapitalGains, CapitalGains.class, Dashboard.Config.EARNING_TYPE,
                            Policy.MULTIPLE);
        }
    }

    /* package */ record ContributorRecord(String label, Security security, String categoryLabel, boolean needsExplanation,
                    Money value, boolean isPositiveContribution)
    {
    }

    public TopContributorsWidget(Widget widget, DashboardData dashboardData)
    {
        super(widget, dashboardData);

        addConfig(new ReportingPeriodConfig(this));
        addConfig(new DataSeriesConfig(this, false));
        addConfig(new ContributorsLayoutConfig(this));
        addConfig(new CapitalGainsConfig(this));
        addConfig(new CountConfig(this));
    }

    @Override
    public Supplier<ClientPerformanceSnapshot> getUpdateTask()
    {
        return () -> {
            PerformanceIndex index = getDashboardData().calculate(get(DataSeriesConfig.class).getDataSeries(),
                            get(ReportingPeriodConfig.class).getReportingPeriod().toInterval(LocalDate.now()));
            return index.getClientPerformanceSnapshot(true).orElseThrow(IllegalArgumentException::new);
        };
    }

    @Override
    protected List<DisplayRow> buildDisplayRows(ClientPerformanceSnapshot snapshot)
    {
        Set<ContributorsLayout> layouts = get(ContributorsLayoutConfig.class).getValues();
        boolean onlySecurities = layouts.contains(ContributorsLayout.ONLY_SECURITIES);

        Set<CapitalGains> capitalGains = get(CapitalGainsConfig.class).getValues();
        var hidden = EnumSet.noneOf(CategoryType.class);
        if (!capitalGains.isEmpty() && !capitalGains.contains(CapitalGains.UNREALIZED))
            hidden.add(CategoryType.CAPITAL_GAINS);
        if (!capitalGains.isEmpty() && !capitalGains.contains(CapitalGains.REALIZED))
            hidden.add(CategoryType.REALIZED_CAPITAL_GAINS);

        var records = buildRecords(snapshot, onlySecurities, hidden);
        if (onlySecurities)
            records = mergeBySecurity(records);
        records.sort(Comparator.comparingLong((ContributorRecord r) -> r.value().getAmount()).reversed());

        return records.stream().map(r -> {
            var label = r.needsExplanation() ? String.format("%s <em>(%s)</em>", TextUtil.escapeHtml(r.label()), //$NON-NLS-1$
                            TextUtil.escapeHtml(r.categoryLabel())) : TextUtil.escapeHtml(r.label());
            return new DisplayRow(r.security(), label, Values.Money.format(r.value(), getClient().getBaseCurrency()),
                            r.isPositiveContribution());
        }).toList();
    }

    /**
     * This layout does not name the category, so the unrealized and the
     * realized gains of one security would read as the same row twice.
     */
    /* package */ static List<ContributorRecord> mergeBySecurity(List<ContributorRecord> records)
    {
        var merged = new LinkedHashMap<Security, ContributorRecord>();
        for (var r : records)
        {
            merged.merge(r.security(), r, (a, b) -> {
                var sum = a.value().add(b.value());
                return new ContributorRecord(a.label(), a.security(), a.categoryLabel(), false, sum,
                                sum.getAmount() > 0);
            });
        }

        return merged.values().stream().filter(r -> r.value().getAmount() != 0)
                        .collect(Collectors.toCollection(ArrayList::new));
    }

    private List<ContributorRecord> buildRecords(ClientPerformanceSnapshot snapshot, boolean onlySecurities,
                    Set<CategoryType> hidden)
    {
        var records = new ArrayList<ContributorRecord>();

        var onlySecuritiesCategories = EnumSet.of(CategoryType.CAPITAL_GAINS, CategoryType.REALIZED_CAPITAL_GAINS);

        for (var type : CategoryType.values()) // NOSONAR
        {
            if (type == CategoryType.INITIAL_VALUE || type == CategoryType.FINAL_VALUE || hidden.contains(type))
                continue;

            if (onlySecurities && !onlySecuritiesCategories.contains(type))
                continue;

            var category = snapshot.getCategoryByType(type);
            if (category == null)
                continue;

            var needsExplanation = type == CategoryType.EARNINGS || type == CategoryType.FEES
                            || type == CategoryType.TAXES || type == CategoryType.CURRENCY_GAINS;

            for (Position position : category.getPositions())
            {
                Money value = position.getValue();
                if (value.getAmount() == 0)
                    continue;

                boolean isPositive;
                if (value.getAmount() > 0)
                    isPositive = "+".equals(category.getSign()); //$NON-NLS-1$
                else
                    isPositive = "-".equals(category.getSign()); //$NON-NLS-1$

                records.add(new ContributorRecord(position.getLabel(), position.getSecurity(), category.getLabel(),
                                needsExplanation, value, isPositive));
            }
        }

        return records;
    }
}
