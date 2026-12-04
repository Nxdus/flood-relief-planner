package com.oop.backend.data.node;

import com.oop.backend.domain.Model.Node;
import com.oop.backend.domain.Model.NodeKind;
import jakarta.persistence.*;

@Entity
@Table(name = "node")
@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
@DiscriminatorColumn(name = "kind", length = 16)
public abstract class NodeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private int nodeNo;
    private String name;
    private Double latitude;
    private Double longitude;

    protected NodeEntity() {}

    protected abstract NodeKind kind();
    protected Double capacityM3() { return null; }

    public Node toDomain() {
        return new Node(id, nodeNo, kind(), name, latitude, longitude, capacityM3());
    }
}
