create table task_transitions_v3 (
  id integer primary key,
  project_id text not null,
  task_id text not null,
  from_state text not null,
  to_state text not null,
  actor text not null,
  reason text,
  at integer not null
);
insert into task_transitions_v3 (id, project_id, task_id, from_state, to_state, actor, reason, at)
select
  tr.id,
  coalesce(
    (select t.project_id from tasks t where t.id = tr.task_id),
    (select p.id from projects p where (select count(*) from projects) = 1)
  ),
  tr.task_id, tr.from_state, tr.to_state, tr.actor, tr.reason, tr.at
from task_transitions tr;
drop table task_transitions;
alter table task_transitions_v3 rename to task_transitions;

create table task_deps_v3 (
  project_id text not null,
  task_id text not null,
  depends_on text not null,
  primary key (project_id, task_id, depends_on)
);
insert into task_deps_v3 (project_id, task_id, depends_on)
select t.project_id, d.task_id, d.depends_on
from task_deps d join tasks t on t.id = d.task_id;
drop table task_deps;
alter table task_deps_v3 rename to task_deps;

alter table verifications add column project_id text;
update verifications
set project_id = (select t.project_id from tasks t where t.id = verifications.task_id)
where task_id is not null;

create table tasks_v3 (
  project_id text not null references projects(id),
  id text not null,
  title text not null,
  state text not null,
  role text,
  doc_path text not null,
  content_hash text not null,
  mtime integer not null,
  primary key (project_id, id)
);
insert into tasks_v3 (project_id, id, title, state, role, doc_path, content_hash, mtime)
select project_id, id, title, state, role, doc_path, content_hash, mtime from tasks;
drop table tasks;
alter table tasks_v3 rename to tasks;
create index ix_tasks_project on tasks(project_id, state);
