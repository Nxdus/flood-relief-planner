package com.oop.backend.data.node;

import com.oop.backend.domain.Model.NodeKind;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;

@Entity
@DiscriminatorValue("LAUNCH_POINT")
public class LaunchPoint extends NodeEntity {
    protected LaunchPoint() {}

    @Override
    protected NodeKind kind() { return NodeKind.LAUNCH_POINT; }
}
