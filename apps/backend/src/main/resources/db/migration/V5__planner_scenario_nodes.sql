create table scenario_node (
    scenario_id bigint not null references scenario(id) on delete cascade,
    node_id bigint not null references node(id) on delete cascade,
    primary key (scenario_id, node_id)
);
create index scenario_node_node_idx on scenario_node(node_id);
