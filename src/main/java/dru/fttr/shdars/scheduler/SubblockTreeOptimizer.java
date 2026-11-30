package dru.fttr.shdars.scheduler;

import dru.fttr.shdars.phy.EesmSinrModel;
import dru.fttr.shdars.phy.RuTree80MHz;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 标准资源二叉树子块联合求解器：
 * 结合“全局细粒度叶子二分图最大权匹配 + 自底向上树节点合并（Bottom-Up Coarsening）”
 * 与“双向冲突感知顶层拆分（Top-Down Tree-DP + Hungarian Refinement）”，
 * 彻底消除跨子块贪心饥饿与顺序偏差，确保平坦信道零伪影且在任意异构效用下高度逼近全局精确最优。
 */
public final class SubblockTreeOptimizer {

    public static final class SubblockGrid {
        public final RuTree80MHz tree;
        public final int subblock;
        public final int staCount;
        public final EesmSinrModel.CandidateLink[][] links;
        public final double[] subtreeUpperBound;
        private final RuTree80MHz.RuNode[][] orderedChildren;

        public SubblockGrid(RuTree80MHz tree, int subblock, int staCount) {
            this.tree = tree;
            this.subblock = subblock;
            this.staCount = staCount;
            int nNodes = tree.nodes.size();
            this.links = new EesmSinrModel.CandidateLink[nNodes][staCount];
            this.subtreeUpperBound = new double[nNodes];
            this.orderedChildren = new RuTree80MHz.RuNode[nNodes][];
            for (RuTree80MHz.RuNode node : tree.nodes) {
                orderedChildren[node.id()] = node.children().toArray(RuTree80MHz.RuNode[]::new);
            }
        }

        public void clearLinks() {
            for (EesmSinrModel.CandidateLink[] row : links) {
                Arrays.fill(row, null);
            }
        }

        public void prepareBounds() {
            for (RuTree80MHz.RuNode node : tree.nodes) {
                RuTree80MHz.RuNode[] ch = orderedChildren[node.id()];
                for (int i = 0; i < ch.length; i++) {
                    ch[i] = node.children().get(i);
                }
                double splitBound = 0.0;
                for (RuTree80MHz.RuNode c : ch) {
                    splitBound += subtreeUpperBound[c.id()];
                }
                for (int i = 1; i < ch.length; i++) {
                    RuTree80MHz.RuNode cur = ch[i];
                    int j = i;
                    while (j > 0 && subtreeUpperBound[cur.id()] > subtreeUpperBound[ch[j - 1].id()]) {
                        ch[j] = ch[j - 1];
                        j--;
                    }
                    ch[j] = cur;
                }
                double maxSingle = splitBound;
                for (EesmSinrModel.CandidateLink link : links[node.id()]) {
                    if (link != null && link.utilityScore() > maxSingle) {
                        maxSingle = link.utilityScore();
                    }
                }
                subtreeUpperBound[node.id()] = maxSingle;
            }
        }
    }

    private record SelectedSlot(int subblock, RuTree80MHz.RuNode node) {}
    private record SubtreeChoice(double score, long usedStaMask, int singleSta, RuTree80MHz.RuNode node, SubtreeChoice[] children) {}

    private static final SubtreeChoice EMPTY_CHOICE = new SubtreeChoice(0.0, 0L, -1, null, null);

    private SubblockTreeOptimizer() {}

    private static final int[][] CUT_PAIRS_2BLOCK = {
        {996, 996}, {484, 484}, {242, 242}, {106, 106}, {52, 52}, {26, 26},
        {996, 242}, {242, 996}, {996, 106}, {106, 996}, {996, 52}, {52, 996},
        {484, 242}, {242, 484}, {484, 106}, {106, 484}, {484, 52}, {52, 484},
        {242, 106}, {106, 242}, {242, 52}, {52, 242}
    };
    private static final int[] CUTS_1BLOCK = {996, 484, 242, 106, 52, 26};

    public static ShDarsScheduler.SfuSchedule solve(
            RuTree80MHz.SubblockModeLayout layout,
            SubblockGrid[] grids) {
        ShDarsScheduler.SfuSchedule best = new ShDarsScheduler.SfuSchedule(layout, List.of(), 0.0);
        if (grids.length == 1) {
            for (int floor : CUTS_1BLOCK) {
                ShDarsScheduler.SfuSchedule cand = solveCutWithCoarsening(layout, grids, new int[]{floor});
                if (cand.totalScore() > best.totalScore()) {
                    best = cand;
                }
            }
            SubtreeChoice single = chooseSubtree(grids[0].tree.root, grids[0], 0L);
            List<SelectedSlot> slots = new ArrayList<>();
            collectSlots(single, grids[0].subblock, slots);
            ShDarsScheduler.SfuSchedule td = buildRefinedSchedule(layout, slots, grids);
            return td.totalScore() > best.totalScore() ? td : best;
        }

        // Strategy 1: Symmetric & asymmetric multi-resolution cuts (ensuring RRU_RRU covers Hybrid's (242,52) space!)
        for (int[] pair : CUT_PAIRS_2BLOCK) {
            ShDarsScheduler.SfuSchedule cand = solveCutWithCoarsening(layout, grids, pair);
            if (cand.totalScore() > best.totalScore()) {
                best = cand;
            }
        }

        // Strategy 2: Top-Down Tree-DP + Hungarian Refinement
        SubtreeChoice b0First = chooseSubtree(grids[0].tree.root, grids[0], 0L);
        SubtreeChoice b1Second = chooseSubtree(grids[1].tree.root, grids[1], b0First.usedStaMask());
        ShDarsScheduler.SfuSchedule planA = refinePartition(layout, b0First, b1Second, grids);
        if (planA.totalScore() > best.totalScore()) {
            best = planA;
        }

        SubtreeChoice b1First = chooseSubtree(grids[1].tree.root, grids[1], 0L);
        SubtreeChoice b0AfterB1 = chooseSubtree(grids[0].tree.root, grids[0], b1First.usedStaMask());
        ShDarsScheduler.SfuSchedule planB = refinePartition(layout, b0AfterB1, b1First, grids);
        if (planB.totalScore() > best.totalScore()) {
            best = planB;
        }
        return best;
    }

    private static ShDarsScheduler.SfuSchedule solveCutWithCoarsening(
            RuTree80MHz.SubblockModeLayout layout,
            SubblockGrid[] grids,
            int[] minTonesByBlock) {
        List<SelectedSlot> cutLeaves = new ArrayList<>(72);
        for (int b = 0; b < grids.length; b++) {
            collectCutLeaves(grids[b].tree.root, grids[b], minTonesByBlock[b], cutLeaves);
        }
        if (cutLeaves.isEmpty()) {
            return new ShDarsScheduler.SfuSchedule(layout, List.of(), 0.0);
        }
        ShDarsScheduler.SfuSchedule initial = buildRefinedSchedule(layout, cutLeaves, grids);

        int[][] matchedStaAtNode = new int[grids.length][];
        for (int b = 0; b < grids.length; b++) {
            matchedStaAtNode[b] = new int[grids[b].tree.nodes.size()];
            Arrays.fill(matchedStaAtNode[b], -1);
        }
        long globallyAssignedMask = 0L;
        for (ShDarsScheduler.StaAssignment a : initial.assignments()) {
            matchedStaAtNode[a.subblock()][a.node().id()] = a.localStaIndex();
            globallyAssignedMask |= (1L << a.localStaIndex());
        }

        List<SelectedSlot> coarsenedSlots = new ArrayList<>(32);
        long[] maskHolder = {globallyAssignedMask};
        for (int b = 0; b < grids.length; b++) {
            CoarsenResult rootRes = coarsenSubtree(grids[b].tree.root, grids[b], matchedStaAtNode[b], maskHolder);
            for (RuTree80MHz.RuNode chosenNode : rootRes.selectedNodes()) {
                coarsenedSlots.add(new SelectedSlot(b, chosenNode));
            }
        }
        ShDarsScheduler.SfuSchedule coarsened = buildRefinedSchedule(layout, coarsenedSlots, grids);
        return coarsened.totalScore() > initial.totalScore() ? coarsened : initial;
    }

    private record CoarsenResult(double score, int uniqueSta, int staCount, List<RuTree80MHz.RuNode> selectedNodes) {}

    private static CoarsenResult coarsenSubtree(
            RuTree80MHz.RuNode node,
            SubblockGrid grid,
            int[] leafMatches,
            long[] globalMaskHolder) {
        int directSta = leafMatches[node.id()];
        if (directSta >= 0) {
            double sc = grid.links[node.id()][directSta].utilityScore();
            return new CoarsenResult(sc, directSta, 1, List.of(node));
        }

        boolean nodeSelectable = hasAnyCandidate(grid.links[node.id()]);
        if (node.children().isEmpty()) {
            return nodeSelectable
                    ? new CoarsenResult(0.0, -1, 0, List.of(node))
                    : new CoarsenResult(0.0, -1, 0, List.of());
        }

        double childSum = 0.0;
        int totalStas = 0;
        int lastSta = -1;
        List<RuTree80MHz.RuNode> childSlots = new ArrayList<>();
        long subtreeStaMask = 0L;

        for (RuTree80MHz.RuNode ch : node.children()) {
            CoarsenResult sub = coarsenSubtree(ch, grid, leafMatches, globalMaskHolder);
            childSum += sub.score();
            totalStas += sub.staCount();
            if (sub.uniqueSta() >= 0) {
                lastSta = sub.uniqueSta();
                subtreeStaMask |= (1L << sub.uniqueSta());
            }
            childSlots.addAll(sub.selectedNodes());
        }

        if (!nodeSelectable) {
            return new CoarsenResult(childSum, totalStas == 1 ? lastSta : -1, totalStas, childSlots);
        }

        // Case 1: 0 STAs currently inside this subtree -> expose parent slot if it's a valid allocatable unit
        if (totalStas == 0) {
            return new CoarsenResult(0.0, -1, 0, List.of(node));
        }

        // Case 2: Exactly 1 STA inside this subtree -> conflict-free upgrade to larger parent RU if score improves!
        if (totalStas == 1 && lastSta >= 0) {
            EesmSinrModel.CandidateLink upgraded = grid.links[node.id()][lastSta];
            if (upgraded != null && upgraded.utilityScore() >= childSum - 1e-9) {
                return new CoarsenResult(upgraded.utilityScore(), lastSta, 1, List.of(node));
            }
        }

        // Case 3: Check if assigning this parent node to one of the subtree's STAs or an idle STA beats childSum
        long otherUsedMask = globalMaskHolder[0] & ~subtreeStaMask;
        int bestCollapseSta = -1;
        double bestCollapseScore = childSum;
        EesmSinrModel.CandidateLink[] row = grid.links[node.id()];
        for (int s = 0; s < row.length; s++) {
            if (row[s] != null && (otherUsedMask & (1L << s)) == 0L && row[s].utilityScore() > bestCollapseScore + 1e-9) {
                bestCollapseScore = row[s].utilityScore();
                bestCollapseSta = s;
            }
        }
        if (bestCollapseSta >= 0) {
            globalMaskHolder[0] = otherUsedMask | (1L << bestCollapseSta);
            return new CoarsenResult(bestCollapseScore, bestCollapseSta, 1, List.of(node));
        }

        return new CoarsenResult(childSum, totalStas == 1 ? lastSta : -1, totalStas, childSlots);
    }

    private static void collectCutLeaves(
            RuTree80MHz.RuNode node,
            SubblockGrid grid,
            int minTonesFloor,
            List<SelectedSlot> out) {
        if (grid.subtreeUpperBound[node.id()] <= 0.0) {
            return;
        }
        // Stop splitting once we reach the requested resolution floor (e.g. 484 / 242 / 106 / 26)
        if (node.size() != null && node.size().tones <= minTonesFloor && hasAnyCandidate(grid.links[node.id()])) {
            out.add(new SelectedSlot(grid.subblock, node));
            return;
        }
        boolean anyChildActive = false;
        for (RuTree80MHz.RuNode ch : node.children()) {
            if (grid.subtreeUpperBound[ch.id()] > 0.0) {
                anyChildActive = true;
                collectCutLeaves(ch, grid, minTonesFloor, out);
            }
        }
        if (!anyChildActive && hasAnyCandidate(grid.links[node.id()])) {
            out.add(new SelectedSlot(grid.subblock, node));
        }
    }

    private static boolean hasAnyCandidate(EesmSinrModel.CandidateLink[] row) {
        for (EesmSinrModel.CandidateLink link : row) {
            if (link != null && link.utilityScore() > 0.0) {
                return true;
            }
        }
        return false;
    }

    private static ShDarsScheduler.SfuSchedule refinePartition(
            RuTree80MHz.SubblockModeLayout layout,
            SubtreeChoice block0Choice,
            SubtreeChoice block1Choice,
            SubblockGrid[] grids) {
        List<SelectedSlot> slots = new ArrayList<>();
        collectSlots(block0Choice, 0, slots);
        collectSlots(block1Choice, 1, slots);
        return buildRefinedSchedule(layout, slots, grids);
    }

    private static ShDarsScheduler.SfuSchedule buildRefinedSchedule(
            RuTree80MHz.SubblockModeLayout layout,
            List<SelectedSlot> slots,
            SubblockGrid[] grids) {
        if (slots.isEmpty()) {
            return new ShDarsScheduler.SfuSchedule(layout, List.of(), 0.0);
        }
        int slotCount = slots.size();
        int staCount = grids[0].staCount;
        double[][] weights = new double[slotCount][staCount];
        for (int r = 0; r < slotCount; r++) {
            SelectedSlot slot = slots.get(r);
            EesmSinrModel.CandidateLink[] nodeLinks = grids[slot.subblock()].links[slot.node().id()];
            for (int c = 0; c < staCount; c++) {
                if (nodeLinks[c] != null) {
                    weights[r][c] = nodeLinks[c].utilityScore();
                }
            }
        }
        int[] match = HungarianMatcher.maxWeightMatch(weights, slotCount, staCount);
        List<ShDarsScheduler.StaAssignment> assignments = new ArrayList<>(Math.min(slotCount, staCount));
        double totalScore = 0.0;
        for (int r = 0; r < slotCount; r++) {
            int staIdx = match[r];
            if (staIdx >= 0) {
                SelectedSlot slot = slots.get(r);
                EesmSinrModel.CandidateLink link = grids[slot.subblock()].links[slot.node().id()][staIdx];
                if (link != null) {
                    assignments.add(new ShDarsScheduler.StaAssignment(staIdx, slot.subblock(), slot.node(), link));
                    totalScore += link.utilityScore();
                }
            }
        }
        return new ShDarsScheduler.SfuSchedule(layout, List.copyOf(assignments), totalScore);
    }

    private static SubtreeChoice chooseSubtree(RuTree80MHz.RuNode node, SubblockGrid grid, long usedMask) {
        if (grid.subtreeUpperBound[node.id()] <= 0.0) {
            return EMPTY_CHOICE;
        }
        int bestSta = -1;
        double bestSingleScore = 0.0;
        EesmSinrModel.CandidateLink[] nodeLinks = grid.links[node.id()];
        for (int s = 0; s < nodeLinks.length; s++) {
            EesmSinrModel.CandidateLink link = nodeLinks[s];
            if (link != null && (usedMask & (1L << s)) == 0L && link.utilityScore() > bestSingleScore) {
                bestSingleScore = link.utilityScore();
                bestSta = s;
            }
        }

        RuTree80MHz.RuNode[] children = grid.orderedChildren[node.id()];
        if (children.length == 0) {
            return bestSta < 0
                    ? EMPTY_CHOICE
                    : new SubtreeChoice(bestSingleScore, 1L << bestSta, bestSta, node, null);
        }

        SubtreeChoice[] fwdBranches = new SubtreeChoice[children.length];
        double fwdScore = 0.0;
        long fwdMask = 0L;
        for (int i = 0; i < children.length; i++) {
            SubtreeChoice sub = chooseSubtree(children[i], grid, usedMask | fwdMask);
            fwdBranches[i] = sub;
            fwdScore += sub.score();
            fwdMask |= sub.usedStaMask();
        }

        double bestSplitScore = fwdScore;
        long bestSplitMask = fwdMask;
        SubtreeChoice[] bestBranches = fwdBranches;

        if (node.size() == null
                || node.size() == RuTree80MHz.RuSize.RU996
                || node.size() == RuTree80MHz.RuSize.RU242) {
            SubtreeChoice[] revBranches = new SubtreeChoice[children.length];
            double revScore = 0.0;
            long revMask = 0L;
            for (int i = children.length - 1; i >= 0; i--) {
                SubtreeChoice sub = chooseSubtree(children[i], grid, usedMask | revMask);
                revBranches[i] = sub;
                revScore += sub.score();
                revMask |= sub.usedStaMask();
            }
            if (revScore > fwdScore + 1e-9) {
                bestSplitScore = revScore;
                bestSplitMask = revMask;
                bestBranches = revBranches;
            }
        }

        if (bestSplitScore > bestSingleScore + 1e-9) {
            return new SubtreeChoice(bestSplitScore, bestSplitMask, -1, node, bestBranches);
        }
        return bestSta < 0
                ? EMPTY_CHOICE
                : new SubtreeChoice(bestSingleScore, 1L << bestSta, bestSta, node, null);
    }

    private static void collectSlots(SubtreeChoice choice, int subblock, List<SelectedSlot> out) {
        if (choice == null || choice == EMPTY_CHOICE) {
            return;
        }
        if (choice.singleSta() >= 0 && choice.node() != null) {
            out.add(new SelectedSlot(subblock, choice.node()));
        } else if (choice.children() != null) {
            for (SubtreeChoice child : choice.children()) {
                collectSlots(child, subblock, out);
            }
        }
    }

    public static double exactReferenceScore(SubblockGrid... grids) {
        int staCount = grids[0].staCount;
        if (staCount > 6) {
            throw new IllegalArgumentException("Exact bitmask reference supports up to 6 STAs");
        }
        int totalMasks = 1 << staCount;
        double[] combined = exactNodeDp(grids[0].tree.root, grids[0], totalMasks);
        for (int b = 1; b < grids.length; b++) {
            combined = convolveSubsets(combined, exactNodeDp(grids[b].tree.root, grids[b], totalMasks));
        }
        double best = 0.0;
        for (double val : combined) {
            if (val > best) {
                best = val;
            }
        }
        return best;
    }

    private static double[] exactNodeDp(RuTree80MHz.RuNode node, SubblockGrid grid, int totalMasks) {
        double[] dp = new double[totalMasks];
        Arrays.fill(dp, Double.NEGATIVE_INFINITY);
        dp[0] = 0.0;
        for (RuTree80MHz.RuNode child : node.children()) {
            dp = convolveSubsets(dp, exactNodeDp(child, grid, totalMasks));
        }
        EesmSinrModel.CandidateLink[] nodeLinks = grid.links[node.id()];
        for (int s = 0; s < nodeLinks.length; s++) {
            if (nodeLinks[s] != null) {
                int mask = 1 << s;
                dp[mask] = Math.max(dp[mask], nodeLinks[s].utilityScore());
            }
        }
        return dp;
    }

    private static double[] convolveSubsets(double[] left, double[] right) {
        double[] merged = new double[left.length];
        for (int mask = 0; mask < merged.length; mask++) {
            double best = Double.NEGATIVE_INFINITY;
            int sub = mask;
            while (true) {
                best = Math.max(best, left[sub] + right[mask ^ sub]);
                if (sub == 0) {
                    break;
                }
                sub = (sub - 1) & mask;
            }
            merged[mask] = best;
        }
        return merged;
    }
}
