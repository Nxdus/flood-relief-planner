package com.oop.backend.data.node;

import com.oop.backend.domain.Model.NodeKind;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;

@Entity
@DiscriminatorValue("COMMUNITY")
public class Community extends NodeEntity {
    protected Community() {}

    @Override
    protected NodeKind kind() { return NodeKind.COMMUNITY; }
}
