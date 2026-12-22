package dev.gautomation.server.web;

import dev.gautomation.core.model.GameData;
import dev.gautomation.core.validation.ValidationReport;
import dev.gautomation.core.validation.Validator;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Dados estáticos do jogo (materiais, receitas, árvore). Mudam só quando os packs mudam. */
@RestController
@RequestMapping("/api/data")
public class DataController {

    private final GameData data;

    public DataController(GameData data) {
        this.data = data;
    }

    @GetMapping
    public GameData all() {
        return data;
    }

    @GetMapping("/validation")
    public ValidationReport validation() {
        return new Validator().validate(data);
    }
}
