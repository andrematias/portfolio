package name.abuchen.portfolio.ui.views.tax;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.MessageFormat;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import jakarta.inject.Inject;

import org.eclipse.jface.action.MenuManager;
import org.eclipse.jface.action.ToolBarManager;
import org.eclipse.jface.layout.GridDataFactory;
import org.eclipse.jface.layout.GridLayoutFactory;
import org.eclipse.jface.viewers.ArrayContentProvider;
import org.eclipse.jface.viewers.ColumnLabelProvider;
import org.eclipse.jface.viewers.TableViewer;
import org.eclipse.jface.viewers.TableViewerColumn;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.SashForm;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;

import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.model.TaxonomyTemplate;
import name.abuchen.portfolio.money.CurrencyConverterImpl;
import name.abuchen.portfolio.money.ExchangeRateProviderFactory;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.snapshot.filter.PortfolioClientFilter;
import name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax;
import name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax.Assessment;
import name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax.Darf;
import name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax.Result;
import name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax.Trade;
import name.abuchen.portfolio.ui.Images;
import name.abuchen.portfolio.ui.Messages;
import name.abuchen.portfolio.ui.editor.AbstractFinanceView;
import name.abuchen.portfolio.ui.util.ClientFilterDropDown;
import name.abuchen.portfolio.ui.util.DropDown;
import name.abuchen.portfolio.ui.util.action.MenuContribution;
import name.abuchen.portfolio.ui.util.viewers.CopyPasteSupport;

/** Monthly assessment of the Brazilian income tax on capital gains, with the DARFs to pay. */
public class BrazilianIncomeTaxView extends AbstractFinanceView
{
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MM/yyyy"); //$NON-NLS-1$

    @Inject
    private ExchangeRateProviderFactory factory;

    private static final String CLASSIFICATION_KEY = BrazilianIncomeTaxView.class.getSimpleName() + "-classification"; //$NON-NLS-1$

    private ClientFilterDropDown clientFilter;
    private DropDown classificationFilter;
    private Label hint;
    private TableViewer results;
    private TableViewer darfs;

    @Override
    protected String getDefaultTitle()
    {
        return Messages.LabelBrazilianIncomeTax;
    }

    @Override
    protected void addButtons(ToolBarManager toolBar)
    {
        clientFilter = new ClientFilterDropDown(getClient(), getPreferenceStore(),
                        BrazilianIncomeTaxView.class.getSimpleName(), filter -> notifyModelUpdated());
        toolBar.add(clientFilter);

        classificationFilter = new DropDown(Messages.LabelFilterByClassification, Images.FILTER_OFF, SWT.NONE,
                        manager -> {
                            Optional<Classification> selected = selectedClassification();
                            manager.add(new MenuContribution(Messages.LabelAllSecurities,
                                            () -> selectClassification(null), selected.isEmpty()));
                            for (Taxonomy taxonomy : getClient().getTaxonomies())
                            {
                                MenuManager submenu = new MenuManager(taxonomy.getName());
                                manager.add(submenu);
                                for (Classification c : taxonomy.getAllClassifications())
                                {
                                    if (c.getParent() != null)
                                        submenu.add(new MenuContribution(c.getPathName(false),
                                                        () -> selectClassification(c),
                                                        selected.map(c::equals).orElse(false)));
                                }
                            }
                        });
        updateClassificationImage();
        toolBar.add(classificationFilter);
    }

    /** The portfolios of the selected filter; accounts and weights of the filter do not apply. */
    private Predicate<Portfolio> includedPortfolios()
    {
        if (clientFilter != null && clientFilter.getSelectedFilter() instanceof PortfolioClientFilter filter)
        {
            Set<Object> elements = Set.of(filter.getAllElements());
            return elements::contains;
        }
        return p -> true;
    }

    private Optional<Classification> selectedClassification()
    {
        String id = getPreferenceStore().getString(CLASSIFICATION_KEY);
        if (id == null || id.isEmpty())
            return Optional.empty();
        return getClient().getTaxonomies().stream().map(t -> t.getClassificationById(id)).filter(c -> c != null)
                        .findFirst();
    }

    private void selectClassification(Classification classification)
    {
        getPreferenceStore().setValue(CLASSIFICATION_KEY, classification == null ? "" : classification.getId()); //$NON-NLS-1$
        updateClassificationImage();
        notifyModelUpdated();
    }

    private void updateClassificationImage()
    {
        classificationFilter.setImage(selectedClassification().isPresent() ? Images.FILTER_ON : Images.FILTER_OFF);
    }

    private static void collect(Classification classification, Set<Security> securities)
    {
        for (Assignment assignment : classification.getAssignments())
        {
            if (assignment.getInvestmentVehicle() instanceof Security security)
                securities.add(security);
        }
        classification.getChildren().forEach(child -> collect(child, securities));
    }

    @Override
    protected Control createBody(Composite parent)
    {
        Composite container = new Composite(parent, SWT.NONE);
        GridLayoutFactory.fillDefaults().applyTo(container);

        hint = new Label(container, SWT.WRAP);
        GridDataFactory.fillDefaults().grab(true, false).indent(5, 5).applyTo(hint);

        SashForm sash = new SashForm(container, SWT.VERTICAL);
        GridDataFactory.fillDefaults().grab(true, true).applyTo(sash);

        results = table(sash);
        column(results, Messages.ColumnMonth, 80, SWT.LEFT, r -> month(((Result) r).month()));
        column(results, Messages.ColumnTaxGroup, 200, SWT.LEFT, r -> groupLabel(((Result) r).group()));
        column(results, Messages.ColumnCount, 60, SWT.RIGHT, r -> String.valueOf(((Result) r).count()));
        column(results, Messages.ColumnSalesTotal, 110, SWT.RIGHT, r -> amount(((Result) r).sales()));
        column(results, Messages.ColumnRealizedCapitalGains, 110, SWT.RIGHT, r -> amount(((Result) r).gain()));
        column(results, Messages.ColumnMonthlyExemption, 100, SWT.RIGHT,
                        r -> ((Result) r).hasRule() ? amount(((Result) r).limit()) : ""); //$NON-NLS-1$
        column(results, Messages.ColumnAboveExemption, 110, SWT.LEFT, r -> ((Result) r).hasRule()
                        ? (((Result) r).exceeded() ? Messages.LabelYes : Messages.LabelNo)
                        : ""); //$NON-NLS-1$
        column(results, Messages.ColumnLossOffset, 120, SWT.RIGHT, r -> amount(((Result) r).lossUsed()));
        column(results, Messages.ColumnLossCarriedForward, 130, SWT.RIGHT, r -> amount(((Result) r).lossBalance()));
        column(results, Messages.ColumnTaxableGain, 110, SWT.RIGHT, r -> amount(((Result) r).taxable()));
        column(results, Messages.ColumnEstimatedTax, 110, SWT.RIGHT, r -> amount(((Result) r).estimatedTax()));
        column(results, Messages.ColumnDueDate, 100, SWT.LEFT, r -> date(((Result) r).dueDate()));

        darfs = table(sash);
        column(darfs, Messages.ColumnMonth, 80, SWT.LEFT, d -> month(((Darf) d).month()));
        column(darfs, Messages.ColumnDarfCode, 90, SWT.LEFT, d -> ((Darf) d).code());
        column(darfs, Messages.ColumnTaxGroup, 200, SWT.LEFT, d -> darfLabel((Darf) d));
        column(darfs, Messages.ColumnEstimatedTax, 110, SWT.RIGHT, d -> amount(((Darf) d).tax()));
        column(darfs, Messages.ColumnWithheldTax, 120, SWT.RIGHT, d -> amount(((Darf) d).withheld()));
        column(darfs, Messages.ColumnWithholdingDeducted, 120, SWT.RIGHT, d -> amount(((Darf) d).deducted()));
        column(darfs, Messages.ColumnCarriedFromPreviousMonths, 110, SWT.RIGHT, d -> amount(((Darf) d).carried()));
        column(darfs, Messages.ColumnPayable, 110, SWT.RIGHT, d -> amount(((Darf) d).payable()));
        column(darfs, Messages.ColumnDueDate, 100, SWT.LEFT, d -> date(((Darf) d).dueDate()));

        sash.setWeights(3, 2);

        notifyModelUpdated();
        return container;
    }

    @Override
    public void notifyModelUpdated()
    {
        if (results == null || results.getControl().isDisposed())
            return;

        boolean hasTaxonomy = BrazilianIncomeTax.findTaxonomy(getClient()).isPresent();
        String templateName = Optional.ofNullable(TaxonomyTemplate.byId(BrazilianIncomeTax.TAXONOMY_KEY))
                        .map(TaxonomyTemplate::getName).orElse(BrazilianIncomeTax.TAXONOMY_KEY);
        String name = BrazilianIncomeTax.findTaxonomy(getClient()).map(Taxonomy::getName).orElse(templateName);
        hint.setText(MessageFormat.format(hasTaxonomy ? Messages.LabelBrazilianIncomeTaxScope
                        : Messages.LabelBrazilianIncomeTaxMissingTaxonomy, name));
        hint.getParent().layout(true);

        Assessment assessment = new Assessment(List.of(), List.of());
        Optional<Taxonomy> taxonomy = BrazilianIncomeTax.findTaxonomy(getClient());
        if (taxonomy.isPresent())
        {
            List<Trade> trades = BrazilianIncomeTax.trades(getClient(), taxonomy.get(), includedPortfolios(),
                            new CurrencyConverterImpl(factory, getClient().getBaseCurrency()));

            Optional<Classification> classification = selectedClassification();
            if (classification.isPresent())
            {
                Set<Security> included = new HashSet<>();
                collect(classification.get(), included);
                trades = trades.stream().filter(t -> included.contains(t.security())).toList();
            }

            assessment = BrazilianIncomeTax.assess(BrazilianIncomeTax.sales(trades),
                            BrazilianIncomeTax.DEFAULT_RULES);
        }
        results.setInput(assessment.results());
        darfs.setInput(assessment.darfs().reversed());
    }

    private TableViewer table(Composite parent)
    {
        TableViewer viewer = new TableViewer(parent, SWT.FULL_SELECTION | SWT.MULTI);
        CopyPasteSupport.enableFor(viewer);
        viewer.getTable().setHeaderVisible(true);
        viewer.getTable().setLinesVisible(true);
        viewer.setContentProvider(ArrayContentProvider.getInstance());
        return viewer;
    }

    private void column(TableViewer viewer, String label, int width, int style, Function<Object, String> text)
    {
        TableViewerColumn column = new TableViewerColumn(viewer, style);
        column.getColumn().setText(label);
        column.getColumn().setWidth(width);
        column.setLabelProvider(new ColumnLabelProvider()
        {
            @Override
            public String getText(Object element)
            {
                return text.apply(element);
            }
        });
    }

    private String groupLabel(String group)
    {
        if (BrazilianIncomeTax.DAY_TRADE.equals(group))
            return Messages.LabelBrazilianIncomeTaxDayTrade;
        return BrazilianIncomeTax.findTaxonomy(getClient()).map(Taxonomy::getAllClassifications)
                        .flatMap(all -> all.stream().filter(c -> group.equals(c.getKey())).findFirst())
                        .map(Classification::getName).orElse(group);
    }

    private String darfLabel(Darf darf)
    {
        if (BrazilianIncomeTax.DARF_EXCHANGE.equals(darf.code()))
            return groupLabel(BrazilianIncomeTax.STOCKS) + ", " + groupLabel(BrazilianIncomeTax.REIT) + ", " //$NON-NLS-1$ //$NON-NLS-2$
                            + Messages.LabelBrazilianIncomeTaxDayTrade;
        if (BrazilianIncomeTax.DARF_CRYPTO.equals(darf.code()))
            return groupLabel(BrazilianIncomeTax.CRYPTO);
        return groupLabel(darf.label());
    }

    private static String month(YearMonth month)
    {
        return MONTH.format(month);
    }

    private static String date(LocalDate date)
    {
        return Values.Date.format(date);
    }

    private static String amount(BigDecimal value)
    {
        return Values.Amount.format(value.movePointRight(Values.Amount.precision()).setScale(0, RoundingMode.HALF_UP)
                        .longValueExact());
    }
}
