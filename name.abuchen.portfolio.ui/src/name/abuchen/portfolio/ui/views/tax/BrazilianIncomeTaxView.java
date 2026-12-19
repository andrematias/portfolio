package name.abuchen.portfolio.ui.views.tax;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.MessageFormat;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.function.Function;

import jakarta.inject.Inject;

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
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.model.TaxonomyTemplate;
import name.abuchen.portfolio.money.CurrencyConverterImpl;
import name.abuchen.portfolio.money.ExchangeRateProviderFactory;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax;
import name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax.Assessment;
import name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax.Darf;
import name.abuchen.portfolio.snapshot.tax.BrazilianIncomeTax.Result;
import name.abuchen.portfolio.ui.Messages;
import name.abuchen.portfolio.ui.editor.AbstractFinanceView;
import name.abuchen.portfolio.ui.util.viewers.CopyPasteSupport;

/** Monthly assessment of the Brazilian income tax on capital gains, with the DARFs to pay. */
public class BrazilianIncomeTaxView extends AbstractFinanceView
{
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MM/yyyy"); //$NON-NLS-1$

    @Inject
    private ExchangeRateProviderFactory factory;

    private Label hint;
    private TableViewer results;
    private TableViewer darfs;

    @Override
    protected String getDefaultTitle()
    {
        return Messages.LabelBrazilianIncomeTax;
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

        Assessment assessment = BrazilianIncomeTax.assess(getClient(),
                        new CurrencyConverterImpl(factory, getClient().getBaseCurrency()));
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
