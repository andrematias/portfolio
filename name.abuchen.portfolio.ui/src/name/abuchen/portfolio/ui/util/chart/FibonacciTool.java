package name.abuchen.portfolio.ui.util.chart;

import java.text.DecimalFormat;
import java.util.List;

import org.eclipse.swt.SWT;
import org.eclipse.swt.events.PaintEvent;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Event;

import name.abuchen.portfolio.ui.util.Colors;
import name.abuchen.portfolio.ui.util.chart.ChartToolsManager.ChartTool;
import name.abuchen.portfolio.ui.util.chart.ChartToolsManager.Spot;

/**
 * Draws a Fibonacci retracement over the chart: from where a move started to
 * where it ended, with a line at every level from the start of the move to the
 * right edge of the plot, labelled on its left end. Level 0% is the end of the move, 100% its start.
 * Drawn like the measurement tool: click and drag, or click twice.
 */
class FibonacciTool implements ChartTool
{
    static final List<Double> RATIOS = List.of(0.0, 0.236, 0.382, 0.5, 0.618, 0.786, 1.0);

    record Level(double ratio, double value)
    {
    }

    private static final int PADDING = ChartToolsManager.PADDING;
    private static final int LABEL_ALPHA = 150;

    private final TimelineChart chart;
    private final Color color;

    private boolean redrawOnMove = false;
    private Spot start;
    private Spot end;

    FibonacciTool(TimelineChart chart, Color color)
    {
        this.chart = chart;
        this.color = color;
    }

    /** the price of each level of a move from start to end */
    static List<Level> levels(double start, double end)
    {
        return RATIOS.stream().map(ratio -> new Level(ratio, end - (end - start) * ratio)).toList();
    }

    /** "61,8%  11.843,71": the ratio with at most one decimal, the price with two */
    static String label(Level level)
    {
        var percent = new DecimalFormat("0.#%"); //$NON-NLS-1$
        var price = new DecimalFormat("#,##0.00"); //$NON-NLS-1$
        return percent.format(level.ratio()) + "  " + price.format(level.value()); //$NON-NLS-1$
    }

    @Override
    public void onMouseDown(Event e)
    {
        if (e.button != 1)
            return;

        if (redrawOnMove) // click'n'click mode
            end = Spot.from(e, chart);
        else // new retracement
            start = end = Spot.from(e, chart);

        redrawOnMove = true;
        chart.redraw();
    }

    @Override
    public void onMouseMove(Event e)
    {
        if (!redrawOnMove)
            return;

        end = Spot.from(e, chart);
        chart.redraw();
    }

    @Override
    public void onMouseUp(Event e)
    {
        if (start == null || e.button != 1)
            return;

        // if enough time has elapsed, assume it was click'n'drag
        // mode (otherwise continue in click'n'click mode)
        if (e.time - start.time() > 300)
            redrawOnMove = false;

        end = Spot.from(e, chart);
        chart.redraw();
    }

    @Override
    public void paintControl(PaintEvent e)
    {
        if (start == null || end == null || start.valueYAxis() == end.valueYAxis())
            return;

        Point p1 = start.toPoint(chart);
        Point p2 = end.toPoint(chart);
        int right = ((Composite) chart.getPlotArea().getControl()).getClientArea().width;
        int left = Math.min(p1.x, p2.x);
        var yAxis = chart.getAxisSet().getYAxis(0);

        int antiAlias = e.gc.getAntialias();
        try
        {
            e.gc.setAntialias(SWT.ON);
            e.gc.setLineWidth(1);
            e.gc.setForeground(color);
            e.gc.setBackground(color);

            e.gc.setLineStyle(SWT.LINE_DOT);
            e.gc.drawLine(p1.x, p1.y, p2.x, p2.y);
            e.gc.fillOval(p1.x - 2, p1.y - 2, 5, 5);
            e.gc.fillOval(p2.x - 2, p2.y - 2, 5, 5);

            for (Level level : levels(start.valueYAxis(), end.valueYAxis()))
            {
                int y = yAxis.getPixelCoordinate(level.value());
                boolean edge = level.ratio() == 0.0 || level.ratio() == 1.0;

                e.gc.setForeground(color);
                e.gc.setLineStyle(edge ? SWT.LINE_SOLID : SWT.LINE_DASH);
                e.gc.drawLine(left, y, right, y);

                var text = label(level);
                Point extent = e.gc.textExtent(text);
                // left of where the lines start, or just inside them when there is no room
                int x = left - extent.x - 3 * PADDING;
                if (x < PADDING)
                    x = left + 2 * PADDING;
                // see-through, so that the prices under a label stay readable
                e.gc.setAlpha(LABEL_ALPHA);
                e.gc.setBackground(Colors.brighter(color));
                e.gc.fillRoundRectangle(x - 2, y - extent.y / 2, extent.x + 4, extent.y, 4, 4);
                e.gc.setAlpha(255);
                e.gc.setForeground(Colors.getTextColor(color));
                e.gc.drawText(text, x, y - extent.y / 2, true);
            }
        }
        finally
        {
            e.gc.setLineStyle(SWT.LINE_SOLID);
            e.gc.setAntialias(antiAlias);
        }
    }
}
