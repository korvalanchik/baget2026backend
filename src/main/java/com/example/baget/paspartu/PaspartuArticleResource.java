package com.example.baget.paspartu;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping(value = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
public class PaspartuArticleResource {
    private final PaspartuArticleService service;

    public PaspartuArticleResource(PaspartuArticleService service) {
        this.service = service;
    }

    public record ArticleRequest(
            @NotNull @Positive Long partNo,
            @NotBlank @Size(max = 64) String articleCode,
            @NotBlank @Size(max = 120) String name,
            @NotNull Boolean active,
            @NotNull Integer sortOrder
    ) {}

    @GetMapping("/paspartu-articles")
    public List<PaspartuArticleService.Article> active(@RequestParam Long partNo) {
        return service.forPart(partNo);
    }

    @GetMapping("/admin/paspartu-articles")
    public List<PaspartuArticleService.Article> all() {
        return service.all();
    }

    @PostMapping("/admin/paspartu-articles")
    @ResponseStatus(HttpStatus.CREATED)
    public PaspartuArticleService.Article create(@Valid @RequestBody ArticleRequest request) {
        return service.create(toRequest(request));
    }

    @PutMapping("/admin/paspartu-articles/{id}")
    public PaspartuArticleService.Article update(@PathVariable long id, @Valid @RequestBody ArticleStatusRequest request) {
        return service.update(id, request.active(), request.sortOrder());
    }

    public record ArticleStatusRequest(@NotNull Boolean active, @NotNull Integer sortOrder) {}

    private PaspartuArticleService.Request toRequest(ArticleRequest r) {
        return new PaspartuArticleService.Request(r.partNo(), r.articleCode(), r.name(), r.active(), r.sortOrder());
    }
}
