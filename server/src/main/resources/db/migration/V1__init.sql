create table projects (
  id text primary key,
  root_path text not null unique,
  vault_path text not null
);

create table sessions (
  id text primary key,
  project_id text not null references projects(id),
  task_id text,
  cwd text not null,
  branch text,
  state text not null,
  source text,
  started_at integer not null,
  last_event_at integer not null,
  ended_at integer,
  stop_blocks integer not null default 0
);
create index ix_sessions_state on sessions(state, last_event_at);

create table events (
  id integer primary key,
  session_id text not null,
  seq integer not null,
  event text not null,
  tool_use_id text,
  received_at integer not null,
  payload text not null
);
create unique index ux_events_seq on events(session_id, seq);
create unique index ux_events_tool on events(tool_use_id, event) where tool_use_id is not null;

create table tasks (
  id text primary key,
  project_id text not null references projects(id),
  title text not null,
  state text not null,
  role text,
  doc_path text not null,
  content_hash text not null,
  mtime integer not null
);
create index ix_tasks_project on tasks(project_id, state);

create table task_deps (
  task_id text not null,
  depends_on text not null,
  primary key (task_id, depends_on)
);

create table task_transitions (
  id integer primary key,
  task_id text not null,
  from_state text not null,
  to_state text not null,
  actor text not null,
  reason text,
  at integer not null
);

create table verifications (
  id text primary key,
  task_id text,
  session_id text,
  repo_path text not null,
  tree_hash text not null,
  kind text not null,
  command_hash text not null,
  exit_code integer,
  grade text not null,
  test_count integer,
  output_tail text,
  started_at integer not null,
  finished_at integer
);
create index ix_verifications_key on verifications(repo_path, tree_hash, kind, command_hash);
