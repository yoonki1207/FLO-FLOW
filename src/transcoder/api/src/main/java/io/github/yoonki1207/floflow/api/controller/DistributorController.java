package io.github.yoonki1207.floflow.api.controller;

import io.github.yoonki1207.floflow.api.dto.DistributorRequest;
import io.github.yoonki1207.floflow.api.dto.DistributorResponse;
import io.github.yoonki1207.floflow.api.service.DistributorService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/distributors")
public class DistributorController {

    private final DistributorService distributorService;

    public DistributorController(DistributorService distributorService) {
        this.distributorService = distributorService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DistributorResponse register(@RequestBody DistributorRequest request) {
        return distributorService.register(request);
    }

}
