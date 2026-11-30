package school.sptech;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.TimeUnit;

public class Jitter {

    private static final Pattern TEMPO = Pattern.compile(
            "(?:time|tempo)\\s*([=<])\\s*([\\d.,]+)\\s*ms",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern SEM_RESPOSTA_WINDOWS = Pattern.compile(
            "request timed out"
                    + "|tempo limite.*(?:esgotad|excedid)"
                    + "|(?:destination|host|network).*unreachable"
                    + "|(?:destino|host|rede).*inacess",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern SEM_RESPOSTA_LINUX = Pattern.compile(
            "0\\s+(?:packets\\s+)?received"
                    + "|100(?:[.,]0+)?%\\s+packet loss"
                    + "|destination.*unreachable",
            Pattern.CASE_INSENSITIVE);

    private static boolean isWindows() {
        return System.getProperty("os.name")
                .toLowerCase(Locale.ROOT)
                .startsWith("windows");
    }

    private static ProcessBuilder criarPing(String host) {

        if (isWindows()) {
            return new ProcessBuilder(
                    "ping", "-n", "1", "-w", "2000", host);
        }

        return new ProcessBuilder(
                "ping", "-n", "-c", "1", "-W", "2", host);
    }

    private static Double extrairLatencia(String linha) {

        Matcher m = TEMPO.matcher(linha);

        if (!m.find()) {
            return null;
        }

        double valor = Double.parseDouble(
                m.group(2).replace(',', '.'));
        if (m.group(1).equals("<")) {
            return valor / 2.0;
        }

        return valor;
    }

    public static List<Double> obterLatencias(String host, int count) {
        long prazoNanos = System.nanoTime()
                + TimeUnit.SECONDS.toNanos(3L * count + 5);

        return obterLatenciasAte(host, count, prazoNanos).latencias();
    }

    public record ResultadoPing(int enviados, List<Double> latencias) {}

    public static ResultadoPing obterLatenciasAte(
            String host, int count, long prazoNanos) {

        List<Double> latencias = new ArrayList<>();
        int enviados = 0;

        boolean windows = isWindows();

        for (int i = 0; i < count; i++) {

            long restante = prazoNanos - System.nanoTime();

            if (restante <= 0) {
                break;
            }

            Process p = null;

            try {

                p = criarPing(host)
                        .redirectErrorStream(true)
                        .start();

                restante = prazoNanos - System.nanoTime();

                if (restante <= 0 ||
                        !p.waitFor(restante, TimeUnit.NANOSECONDS)) {
                    break;
                }

                int codigo = p.exitValue();

                Double latencia = null;
                boolean semResposta = false;

                try (BufferedReader leitor = new BufferedReader(
                        new InputStreamReader(p.getInputStream()))) {

                    String linha;

                    while ((linha = leitor.readLine()) != null) {

                        Double tempo = extrairLatencia(linha);

                        if (tempo != null) {
                            latencia = tempo;
                        }

                        if (windows) {

                            if (SEM_RESPOSTA_WINDOWS.matcher(linha).find()) {
                                semResposta = true;
                            }

                        } else {

                            if (SEM_RESPOSTA_LINUX.matcher(linha).find()) {
                                semResposta = true;
                            }
                        }
                    }
                }

                if (latencia != null && codigo == 0) {

                    enviados++;
                    latencias.add(latencia);

                } else if (latencia == null
                        && semResposta
                        && (codigo == 0 || codigo == 1)) {
                    enviados++;

                } else {
                    throw new IllegalStateException(
                            "Não foi possível interpretar o ping de "
                                    + host + ". Código: " + codigo);
                }

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();

                throw new IllegalStateException(
                        "Ping interrompido.", e);

            } catch (IOException e) {

                throw new IllegalStateException(
                        "Não foi possível executar o ping.", e);

            } finally {

                if (p != null && p.isAlive()) {
                    p.destroyForcibly();
                }
            }
        }

        return new ResultadoPing(enviados, latencias);
    }

    public static double calcularJitter(List<Double> latencias) {

        if (latencias.size() < 2) {
            return 0.0;
        }

        double soma = 0;

        for (int i = 1; i < latencias.size(); i++) {
            soma += Math.abs(latencias.get(i) - latencias.get(i - 1));
        }

        return soma / (latencias.size() - 1);
    }

    public static double media(List<Double> valores) {

        return valores.stream()
                .mapToDouble(Double::doubleValue)
                .average()
                .orElse(0.0);
    }
}
