package com.oop.backend.data.node;

import com.oop.backend.domain.Model.NodeKind;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;

@Entity
@DiscriminatorValue("DEPOT")
public class Depot extends NodeEntity {
    private Double capacityM3;

    protected Depot() {}

    @Override
    protected NodeKind kind() { return NodeKind.DEPOT; }

    @Override
    protected Double capacityM3() { return capacityM3; }
}
