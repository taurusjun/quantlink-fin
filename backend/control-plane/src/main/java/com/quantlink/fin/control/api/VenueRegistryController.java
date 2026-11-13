package com.quantlink.fin.control.api;

import com.quantlink.fin.aeron.VenuePorts;
import com.quantlink.fin.control.market.VenueRegistryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/venue-registry")
public class VenueRegistryController {
    private final VenueRegistryService registry;

    public VenueRegistryController(VenueRegistryService registry) {
        this.registry = registry;
    }

    @GetMapping
    public List<VenuePorts.VenueDescriptor> list() {
        return registry.list();
    }

    @GetMapping("/{venueId}")
    public VenuePorts.VenueDescriptor get(@PathVariable String venueId) {
        return registry.require(venueId);
    }
}
