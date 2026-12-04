package dev.oenzoalmeida.ledgerflow.web;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Geometria de graficos SVG calculada no servidor a partir de dados reais. Sem biblioteca externa. */
public final class Charts {
    private Charts() {}
    public static final double W = 640, H = 220, L = 84, R = 16, T = 16, B = 36;

    public record Tick(double x, double y, String label) {}
    public record Bar(double x, double y, double w, double h, String css, String label) {}
    public record BarChart(List<Bar> bars, List<Tick> yTicks, List<Tick> xTicks) {}
    public record LineChart(String line, String area, List<Tick> yTicks, List<Tick> xTicks, List<double[]> dots) {}

    /** Valores compactos em reais para eixos: R$ 1,2 mil, R$ 3 mi. */
    public static String compact(double v) {
        double a = Math.abs(v); String sign = v < 0 ? "-" : "";
        if (a >= 1_000_000) return sign + "R$ " + trim(a / 1_000_000) + " mi";
        if (a >= 1_000) return sign + "R$ " + trim(a / 1_000) + " mil";
        return sign + "R$ " + trim(a);
    }
    private static String trim(double d) {
        String s = String.format(Locale.forLanguageTag("pt-BR"), "%.1f", d);
        return s.endsWith(",0") ? s.substring(0, s.length() - 2) : s;
    }
    private static double niceMax(double max) {
        if (max <= 0) return 1;
        double p = Math.pow(10, Math.floor(Math.log10(max)));
        for (double m : new double[] { 1, 1.2, 1.5, 2, 2.5, 3, 4, 5, 6, 8, 10 }) if (m * p >= max) return m * p;
        return 10 * p;
    }

    /** Barras agrupadas: entradas (css bar-in) e saidas (css bar-out) por rotulo. */
    public static BarChart bars(List<String> labels, List<BigDecimal> in, List<BigDecimal> out) {
        double max = 0;
        for (int i = 0; i < labels.size(); i++) { max = Math.max(max, in.get(i).doubleValue()); max = Math.max(max, out.get(i).doubleValue()); }
        double top = niceMax(max), plotW = W - L - R, plotH = H - T - B;
        List<Tick> yt = new ArrayList<>(), xt = new ArrayList<>();
        for (int i = 0; i <= 4; i++) { double v = top * i / 4; yt.add(new Tick(0, T + plotH - plotH * i / 4, compact(v).replace("R$ ", ""))); }
        List<Bar> bars = new ArrayList<>();
        int n = Math.max(1, labels.size());
        double slot = plotW / n, bw = Math.min(44, slot * 0.34);
        for (int i = 0; i < labels.size(); i++) {
            double cx = L + slot * i + slot / 2;
            double hi = plotH * in.get(i).doubleValue() / top, ho = plotH * out.get(i).doubleValue() / top;
            bars.add(new Bar(cx - bw - 1, T + plotH - hi, bw, hi, "bar-in", "Entradas " + labels.get(i)));
            bars.add(new Bar(cx + 1, T + plotH - ho, bw, ho, "bar-out", "Saidas " + labels.get(i)));
            xt.add(new Tick(cx, H - 12, labels.get(i)));
        }
        return new BarChart(bars, yt, xt);
    }

    /** Linha com area para uma serie ordenada no tempo. */
    public static LineChart line(List<String> labels, List<BigDecimal> values) {
        int n = values.size();
        double min = 0, max = 0;
        for (BigDecimal v : values) { min = Math.min(min, v.doubleValue()); max = Math.max(max, v.doubleValue()); }
        if (max == min) max = min + 1;
        double top = max > 0 ? niceMax(max) : 0, bot = min < 0 ? -niceMax(-min) : 0;
        if (top == bot) top = bot + 1;
        double plotW = W - L - R, plotH = H - T - B;
        List<Tick> yt = new ArrayList<>(), xt = new ArrayList<>();
        for (int i = 0; i <= 4; i++) { double v = bot + (top - bot) * i / 4; yt.add(new Tick(0, T + plotH - plotH * i / 4, compact(v).replace("R$ ", ""))); }
        StringBuilder p = new StringBuilder(), a = new StringBuilder();
        List<double[]> dots = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double x = n == 1 ? L + plotW / 2 : L + plotW * i / (n - 1);
            double y = T + plotH - plotH * (values.get(i).doubleValue() - bot) / (top - bot);
            p.append(i == 0 ? "M" : "L").append(String.format(Locale.ROOT, "%.1f %.1f ", x, y));
            if (i == 0) a.append(String.format(Locale.ROOT, "M%.1f %.1f ", x, T + plotH));
            a.append(String.format(Locale.ROOT, "L%.1f %.1f ", x, y));
            if (n <= 40) dots.add(new double[] { x, y });
            int step = Math.max(1, (n - 1) / 5);
            if (i % step == 0 || i == n - 1) xt.add(new Tick(x, H - 12, labels.get(i)));
        }
        if (n > 0) a.append(String.format(Locale.ROOT, "L%.1f %.1f Z", L + (n == 1 ? plotW / 2 : plotW), T + plotH));
        return new LineChart(p.toString().trim(), a.toString().trim(), yt, xt, dots);
    }
}
