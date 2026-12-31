// Posts / updates the comment linking a PR's push to its transport review on the workbench.
// Run by .github/workflows/transport-review.yml through actions/github-script.
const MARKER = '<!-- transport-review -->';
// The coordinate previews' comment, which this one replaces in place.
const OLD_MARKER = '<!-- osrs-coordinate-preview -->';

async function postComment(github, { owner, repo }, { number, base, head }) {
  // The link names this push, so it keeps showing these rows after later pushes.
  const page = `https://workbench.collisionlab.world/github/${owner}/${repo}/pull/${number}/files/${base.sha}..${head.sha}`;
  const body = [
    MARKER,
    `**[See this PR's transport changes on the map →](${page})**`,
    `Each changed row is drawn on the planner's map, with its floors, insets and collision. (For ${head.sha.slice(0, 7)}.)`,
  ].join('\n');

  const comments = await github.paginate(github.rest.issues.listComments, { owner, repo, issue_number: number, per_page: 100 });
  const ours = comments.filter(comment => comment.user?.login === 'github-actions[bot]');
  const existing = ours.find(comment => comment.body.includes(MARKER)) ?? ours.find(comment => comment.body.includes(OLD_MARKER));
  if (!existing) await github.rest.issues.createComment({ owner, repo, issue_number: number, body });
  else if (existing.body !== body) await github.rest.issues.updateComment({ owner, repo, comment_id: existing.id, body });
}

const reviewPath = /^src\/main\/resources\/(transports|destinations|sailing)\//;

module.exports = async ({ github, context }) => {
  const { head_repository: source, head_branch: branch } = context.payload.workflow_run;
  if (!source || !branch) return;

  // Fork runs can have an empty pull_requests list. Resolve open PRs from the
  // run's source branch and use their current head so reruns cannot revert links.
  const pulls = await github.paginate(github.rest.pulls.list, {
    ...context.repo, state: 'open', head: `${source.owner.login}:${branch}`, per_page: 100,
  });
  for (const pull of pulls) {
    if (pull.head.repo?.id !== source.id || pull.head.ref !== branch) continue;

    const files = await github.paginate(github.rest.pulls.listFiles, {
      ...context.repo, pull_number: pull.number, per_page: 100,
    });
    if (files.some(file => reviewPath.test(file.filename) || reviewPath.test(file.previous_filename))) {
      await postComment(github, context.repo, pull);
    }
  }
};
