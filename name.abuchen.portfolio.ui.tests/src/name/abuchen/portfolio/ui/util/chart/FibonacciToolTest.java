package name.abuchen.portfolio.ui.util.chart;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.is;

import org.junit.Test;

public class FibonacciToolTest
{
    @Test
    public void testARiseIsMeasuredDownFromItsEnd()
    {
        var levels = FibonacciTool.levels(100, 200);

        assertThat(levels.size(), is(7));
        assertThat(levels.get(0).value(), closeTo(200, 1e-9));
        assertThat(levels.get(1).value(), closeTo(176.4, 1e-9));
        assertThat(levels.get(3).value(), closeTo(150, 1e-9));
        assertThat(levels.get(4).ratio(), is(0.618));
        assertThat(levels.get(4).value(), closeTo(138.2, 1e-9));
        assertThat(levels.get(6).value(), closeTo(100, 1e-9));
    }

    @Test
    public void testAFallIsMeasuredUpFromItsEnd()
    {
        var levels = FibonacciTool.levels(200, 100);

        assertThat(levels.get(0).value(), closeTo(100, 1e-9));
        assertThat(levels.get(4).value(), closeTo(161.8, 1e-9));
        assertThat(levels.get(6).value(), closeTo(200, 1e-9));
    }

    @Test
    public void testLabelShowsRatioAndPriceShortly()
    {
        var locale = java.util.Locale.getDefault();
        try
        {
            java.util.Locale.setDefault(java.util.Locale.of("pt", "BR"));
            assertThat(FibonacciTool.label(new FibonacciTool.Level(0.618, 11843.71159381)), is("61,8%  11.843,71"));
            assertThat(FibonacciTool.label(new FibonacciTool.Level(0.0, 7855.13130053)), is("0%  7.855,13"));
            assertThat(FibonacciTool.label(new FibonacciTool.Level(1.0, 0.05)), is("100%  0,05"));
        }
        finally
        {
            java.util.Locale.setDefault(locale);
        }
    }
}
