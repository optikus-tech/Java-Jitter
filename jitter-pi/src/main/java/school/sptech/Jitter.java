package school.sptech;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.TimeUnit;

public class Jitter {

    private static final Pattern TEMPO =
            Pattern.compile("(?:time|tempo)\\s*[=<]\\s*([\\d.,]+)\\s*ms", Pattern.CASE_INSENSITIVE);

    public static List<Double> obterLatencias(String host, int count) {
        boolean windows = System.getProperty("os.name").toLowerCase().contains("win");
        String param = windows ? "-n" : "-c";
        List<Double> latencias = new ArrayList<>();

        try {
            Process p = new ProcessBuilder("ping", param, String.valueOf(count), host)
                    .redirectErrorStream(true)
                    .start();

            try (BufferedReader leitor = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String linha;
                while ((linha = leitor.readLine()) != null) {
                    Matcher m = TEMPO.matcher(linha);
                    if (m.find()) {
                        latencias.add(Double.parseDouble(m.group(1).replace(',', '.')));
                    }
                }
            }
            int codigoSaida = p.waitFor();

            if (!windows && codigoSaida != 0 && codigoSaida != 1) {
                throw new IllegalStateException(
                        "Erro no comando ping. Código: " + codigoSaida);
            }

            if (latencias.isEmpty() && (windows || codigoSaida == 0)) {
                throw new IllegalStateException(
                        "Não foi possível interpretar o resultado do ping.");
            }

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Ping interrompido.", e);

        } catch (java.io.IOException e) {
            throw new IllegalStateException("Não foi possível executar o ping.", e);
        }

        return latencias;
    }
    public record ResultadoPing(int enviados, List<Double> latencias) {}

    public static ResultadoPing obterLatenciasAte(
            String host, int count, long prazoNanos) {

        List<Double> latencias = new ArrayList<>();
        int enviados = 0;

        for (int i = 0; i < count; i++) {
            long restante = prazoNanos - System.nanoTime();

            if (restante <= 0) {
                break;
            }

            Process p = null;

            try {
                p = new ProcessBuilder(
                        "ping", "-n", "-c", "1", "-W", "2", host)
                        .redirectErrorStream(true)
                        .start();

                restante = prazoNanos - System.nanoTime();

                if (restante <= 0 ||
                        !p.waitFor(restante, TimeUnit.NANOSECONDS)) {
                    break;
                }

                int codigo = p.exitValue();

                if (codigo != 0 && codigo != 1) {
                    throw new IllegalStateException(
                            "Erro no ping. Código: " + codigo);
                }

                Double latencia = null;

                try (BufferedReader leitor = new BufferedReader(
                        new InputStreamReader(p.getInputStream()))) {

                    String linha;

                    while ((linha = leitor.readLine()) != null) {
                        Matcher m = TEMPO.matcher(linha);

                        if (m.find()) {
                            latencia = Double.parseDouble(
                                    m.group(1).replace(',', '.'));
                            break;
                        }
                    }
                }

                if (codigo == 0 && latencia == null) {
                    throw new IllegalStateException(
                            "Resposta do ping não reconhecida.");
                }

                enviados++;

                if (latencia != null) {
                    latencias.add(latencia);
                }

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Ping interrompido.", e);

            } catch (java.io.IOException e) {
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
        return valores.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
    }

    public static void main(String[] args) throws InterruptedException {
        String ipAlvo = "teste.invalid";
        System.out.println("Monitorando latência de " + ipAlvo + "...");

        for (int i = 0; i < 5; i++) {
            List<Double> tempos = obterLatencias(ipAlvo, 10);
            if (!tempos.isEmpty()) {
                System.out.printf("Latência Média: %.2f ms | Jitter: %.2f ms%n",
                        media(tempos), calcularJitter(tempos));
            } else {
                System.out.println("Falha ao contatar o dispositivo (possível perda total de pacotes).");
            }
            Thread.sleep(1000);
        }
    }
}