const assert = require('node:assert/strict');
const { test } = require('node:test');
const run = require('./transport-review-comment');

test('posts only for matching open PRs with transport changes, using their current commits', async () => {
  const context = {
    repo: { owner: 'upstream', repo: 'shortest-path' },
    payload: { workflow_run: {
      head_repository: { id: 10, owner: { login: 'fork' } },
      head_branch: 'transports', head_sha: 'old-head', pull_requests: [],
    } },
  };
  const head = { repo: { id: 10 }, ref: 'transports', sha: 'current-head' };
  const pull = { number: 1, head, base: { sha: 'current-base' } };
  const bot = { login: 'github-actions[bot]' };
  let comments = [
    { id: 11, user: { login: 'someone' }, body: '<!-- transport-review -->' },
    { id: 12, user: bot, body: '<!-- osrs-coordinate-preview -->' },
  ];
  const writes = [];
  const github = {
    paginate: (method, args) => method(args),
    rest: {
      pulls: {
        list: args => {
          assert.equal(args.head, 'fork:transports');
          assert.equal(args.state, 'open');
          return [pull, { ...pull, number: 2 }, { ...pull, number: 3, head: { ...head, repo: { id: 20 } } }];
        },
        listFiles: ({ pull_number }) => {
          assert.notEqual(pull_number, 3);
          return [{ filename: pull_number === 1 ? 'src/main/resources/transports/ships.tsv' : 'README.md' }];
        },
      },
      issues: {
        listComments: () => comments,
        updateComment: args => writes.push(args),
        createComment: args => writes.push(args),
      },
    },
  };

  await run({ github, context });
  assert.equal(writes.length, 1);
  assert.equal(writes[0].comment_id, 12);
  assert.match(writes[0].body, /\/pull\/1\/files\/current-base\.\.current-head/);

  comments = [{ id: 12, user: bot, body: writes[0].body }];
  await run({ github, context });
  assert.equal(writes.length, 1);

  comments = [];
  await run({ github, context });
  assert.equal(writes.length, 2);
  assert.equal(writes[1].issue_number, 1);
});
