import json, re, sys
from collections import Counter
rows=[l.rstrip('\n').split('\t') for l in open(sys.argv[1])]
rows=[r for r in rows if r[0]=='model-to-model' and r[2]!='pass']
def strip(o):
    if isinstance(o, list): return [strip(x) for x in o]
    if isinstance(o, dict): return {k: strip(v) for k,v in o.items() if not (k=='source' and 'defects' in o and 'value' in o)}
    return o
def bag(o): return sorted(json.dumps(x, sort_keys=True) for x in (o if isinstance(o,list) else [o]))
def only_source(why):
    m=re.search(r'expected: (.*?), actual: (.*)$', why)
    return bool(m) and bag(strip(json.loads(m.group(1))))==bag(json.loads(m.group(2)))
def unjudged(o, inside=False):
    """o with each source's defects emptied and its value left out: what a source's own rules decide and read."""
    if isinstance(o, list): return [unjudged(x, inside) for x in o]
    if isinstance(o, dict):
        checked='defects' in o and 'value' in o
        return {k: [] if k=='defects' and checked and inside else unjudged(v, inside or checked and k=='source')
                for k,v in o.items() if not (k=='value' and checked and inside)}
    return o
def only_source_rules(why):
    m=re.search(r'expected: (.*?), actual: (.*)$', why)
    return bool(m) and bag(unjudged(json.loads(m.group(1))))==bag(unjudged(json.loads(m.group(2))))
def step(t, why):
    n=t.split('::')[-1]
    if '::xmlStore::' in t: return 'out','XML'
    if '::units::' in t: return 'out','units of measure'
    if 'semantically same' in why and only_source(why): return '3','lacks only the source record'
    if n in ('constraintOnUnmappedRequiredFieldCanFail','constraintOnUnmappedRequiredFieldCanSucceed','unmappedConstraintPropertiesCauseDefects','unmappedConstraintPropertiesViaQualifierCauseDefects'):
        return '3','a rule reads a required property the mapping leaves out'
    if n in ('testGraphFetchWithPackageConflictingPropertyName','testTargetConstraintsWhenRequiredPropertiesAreNotSpecifiedOnGraphFetchTree'):
        return '3, left','an object of the source written with nothing read of it'
    if n=='testSourceConstraintsWhenRelatedTargetPropertiesAreNotSpecifiedOnGraphFetchTree':
        return '3, left',"the source's own rules, not read or worked out yet; then its rule's read through a list of the record"
    if 'semantically same' in why and only_source_rules(why): return '3, left',"the source's own rules, not read or worked out yet"
    if n=='testSourceConstraintsWithNew': return '8','an object made in a rule'
    if n in ('testIsDistinctConstraint','testIsEqualConstraint'): return '6','isDistinct and isEqual by a tree'
    if n in ('returnCheckResultWithDefectForAParsingErrorWhichCausesMultiplicityConstructionViolationOnSource','returnCheckResultWithDefectForMultiplicityConstructionViolationOnSource'):
        return '3, not solved','a record that cannot be read'
    if n.endswith('ConstraintsSuppressed'): return '3, not solved','rules switched off by an option'
    if n=='returnCheckResultWithDefectForConstraintViolationOnChildOfTarget': return '3, not solved','a rule on a child through an association'
    if '::alloy::explosion::' in t: return '4','one object for each item of a list'
    if '::alloy::merge::' in t: return '4','a merge'
    if n in ('testSimpleUnionAtProperty','testLargeUnionAtProperty','testMultiLevelUnion','testDisjointUnionWithOptionalProperties'): return '4','a property led to several sets'
    if 'golden JSON does not parse' in why and '::sourceRoot::' in t: return 'out',"its expected answer is not JSON (legend-engine's own test lacks a comma or a quote)"
    if 'multiple class matches' in why: return '5',"a name alone that two classes of the whole test model share (legend-engine's harness cuts the model)"
    if 'instanceOf(' in why: return '5','instanceOf'
    if 'match arm' in why or 'TypedMatchRuntime' in why: return '5','match'
    if 'removePropertiesWithNullValues' in why: return '6','removePropertiesWithNullValues'
    if '::alloy::milestoning::' in t: return '6','dated classes over JSON'
    if 'TypedPackageableRef' in why: return '6',"an enumeration's value read by name"
    if "'typeName'" in why: return '5','typeName'
    if 'isNoShorterThan' in why: return '6','isNoShorterThan'
    if n.startswith('testCartesianOnAssociation'): return '4','one object for each item of a list'
    if 'kept where a condition holds' in why: return '4','an object of its owner that may be left out, fetched'
    if n.startswith('testUnionSubTypeSource'): return '5','a union read from a subtype of its source'
    if n in ('testAbstractPropertyRoutes','testMostSpecificWins','simpleSerializeOfOneObjectWithMultipleSubTypes'): return '5','a list led to the sets of several subtypes'
    if n in ('simpleSerializeOfOneObjectWithSubTypeWithNestedAssosiationChecked','simpleSerializeOfOneObjectWithSubTypeWithoutAssoc'): return '5','a property of a subtype'
    if n=='testSourceConstraintsWithNewPropertyAssociation': return '3, not solved','a rule on a child through an association'
    if n.startswith('testPrimitiveTypeMapping'): return '6','primitive types with a rule of their own'
    if n=='simpleM2MMappingEpochDateInMicrosecondsToDate': return '6','a date from microseconds'
    if n=='simpleGraphFetchAndSerialize': return '6','a payload of one object, not a list'
    if n.startswith('supportForPrimitivesAndEnumerations'): return '6','a DateTime written with nine digits, where three are wanted'
    if n=='testDefaultIfEmptyFunctionUsageInMapping': return '6','defaultIfEmpty'
    if n=='canUseFunctionsInAMapping': return '6','at() and first() of a list of objects in a line'
    if '::autoMapping::' in t or 'compileLegendGrammar' in why or 'TypedEval' in why or '::multiStep::' in t or 'golden JSON does not parse' in why or 'transformMapping' in why:
        return 'out',"written in a form lite's runner cannot read"
    return 'out','objects held in memory, or a list with no stated order'
out=[]
for r in rows:
    s,w=step(r[1], r[3]); out.append((s,w,r[1],r[3]))
c=Counter((s,w) for s,w,_,_ in out)
for k,v in sorted(c.items()):
    if k[0]!='?': print(v,k)
print(len(out), Counter(s.split(',')[0] for s,_,_,_ in out))
if len(sys.argv)>2:
    short=lambda t: t.replace('meta::pure::mapping::modelToModel::test::','')
    with open(sys.argv[2],'w') as f:
        for s,w,t,_ in sorted((s,w,short(t),'') for s,w,t,_ in out): f.write(f'{s}\t{w}\t{t}\n')
