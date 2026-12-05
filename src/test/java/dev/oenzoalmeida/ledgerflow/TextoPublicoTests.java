package dev.oenzoalmeida.ledgerflow;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Regressão da apresentação pública: telas, README, documentação e robots.txt não podem trazer termos ou sinais de pontuação vetados. */
class TextoPublicoTests {
    private static final Pattern TERMOS = Pattern.compile(
            "pratoj|miss[aã]o github|chatgpt|instinct|custo zero|sem custo|gratuit|fict[ií]c|\\u2014|\\u2013", Pattern.CASE_INSENSITIVE);

    private static List<Path> arquivosPublicos() throws IOException {
        List<Path> out = new ArrayList<>();
        out.add(Path.of("README.md"));
        for (String dir : new String[] {"src/main/resources/templates", "src/main/resources/static", "docs"}) {
            try (Stream<Path> s = Files.walk(Path.of(dir))) {
                s.filter(Files::isRegularFile)
                        .filter(p -> p.toString().matches(".*\\.(html|md|txt|js|css)$"))
                        .forEach(out::add);
            }
        }
        return out;
    }

    @Test
    void conteudoPublicoNaoTemTermosVetados() throws IOException {
        List<String> achados = new ArrayList<>();
        for (Path p : arquivosPublicos()) {
            String texto = Files.readString(p);
            var m = TERMOS.matcher(texto);
            if (m.find()) achados.add(p + " -> " + m.group());
        }
        assertTrue(achados.isEmpty(), "termos vetados em: " + achados);
    }

    @Test
    void robotsTxtDescreveSoRotasDoLedgerFlow() throws IOException {
        String robots = Files.readString(Path.of("src/main/resources/static/robots.txt"));
        assertTrue(robots.contains("Disallow: /app/"), "robots.txt deve bloquear /app/");
        assertTrue(!robots.contains("/loja") && !robots.contains("/checkout") && !robots.contains("/carrinho"),
                "robots.txt não deve listar rotas de outro sistema");
    }
}
