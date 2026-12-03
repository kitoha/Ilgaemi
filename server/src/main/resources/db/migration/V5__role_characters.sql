create table role_characters (
  project_id text not null references projects(id),
  role text not null,
  character text check (character in ('cat', 'penguin', 'shiba')),
  reviewed_at integer not null,
  primary key (project_id, role)
);
