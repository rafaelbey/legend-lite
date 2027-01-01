// WHAT A QUERY OF A TABLE THAT IS NOT THERE YET SAYS, whichever database lacks it: a deploy makes a deployment's tables, so
// the database's own "no such table" is told by the dataset's name.

/** The table a history records its batches in (HistoryPlanner.METADATA), which `|metadata` reads. */
const RECORD = 'batch_metadata';

/** That `table`, which the database says it lacks, is made by a deploy of `deployment`, where that lands it (`lands`, its
 *  datasets and views); undefined where it does not. */
export function nothingLanded(table: string, deployment: string, lands: readonly { readonly of: string; readonly name: string }[]): string | undefined {
  const lacks = table.toLowerCase() === RECORD ? [deployment]
    : lands.filter((t) => t.name.toLowerCase() === table.toLowerCase()).map((t) => `${t.of}.${t.name}`);
  return lacks.length === 0 ? undefined : `${lacks.join(' or ')} has no table yet: deploy ${deployment} first.`;
}
