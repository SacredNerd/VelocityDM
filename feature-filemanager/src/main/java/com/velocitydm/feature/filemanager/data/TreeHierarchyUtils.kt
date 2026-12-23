package com.velocitydm.feature.filemanager.data

import com.velocitydm.core.storage.prefs.FileSortMode
import com.velocitydm.feature.filemanager.model.FileNodeLocation
import com.velocitydm.feature.filemanager.model.TreeNode

object TreeHierarchyUtils {

    fun flattenTree(
        roots: List<TreeNode>,
        childrenByParentId: Map<String, List<TreeNode>>,
        expandedIds: Set<String>,
        loadingIds: Set<String>,
        activeFocusId: String?
    ): List<TreeNode> {
        val output = ArrayList<TreeNode>(roots.size * 4)

        fun collectBranch(
            nodes: List<TreeNode>,
            ancestorMask: List<Boolean>,
            inActiveBranch: Boolean
        ) {
            nodes.forEachIndexed { idx, node ->
                val isLast = idx == nodes.lastIndex
                val isExpanded = expandedIds.contains(node.id)
                val isLoading = loadingIds.contains(node.id)
                val isSelfOrChildActive = inActiveBranch || node.id == activeFocusId
                val children = childrenByParentId[node.id]
                val updated = node.copy(
                    isExpanded = isExpanded,
                    isLoading = isLoading,
                    childFolderCount = node.childFolderCount ?: children?.count { it.isDirectory },
                    childFileCount = node.childFileCount ?: children?.count {
                        !it.isDirectory &&
                            it.location !is FileNodeLocation.EmptyNotice &&
                            it.location !is FileNodeLocation.PermissionGate
                    },
                    isLastSibling = isLast,
                    ancestorHasNextSibling = ancestorMask,
                    isInActiveBranch = isSelfOrChildActive
                )
                output.add(updated)

                if (isExpanded && !children.isNullOrEmpty()) {
                    val nextMask = if (node.depth == 0) emptyList() else ancestorMask + (!isLast)
                    collectBranch(
                        nodes = children,
                        ancestorMask = nextMask,
                        inActiveBranch = node.id == activeFocusId || inActiveBranch
                    )
                }
            }
        }

        collectBranch(roots, emptyList(), false)
        return output
    }

    fun sortNodes(
        nodes: List<TreeNode>,
        sortMode: FileSortMode,
        ascending: Boolean
    ): List<TreeNode> {
        val gateComparator = compareBy<TreeNode> { it.location !is FileNodeLocation.PermissionGate }
        val dirComparator = compareBy<TreeNode> { !it.isDirectory }
        val baseComparator = when (sortMode) {
            FileSortMode.NAME -> compareBy<TreeNode> { it.name.lowercase() }
            FileSortMode.SIZE -> compareBy<TreeNode> { it.sizeBytes }
            FileSortMode.DATE -> compareBy<TreeNode> { it.lastModifiedMillis }
            FileSortMode.EXTENSION -> compareBy<TreeNode> {
                FileTypeClassifier.extensionOf(it.name)
            }.thenBy { it.name.lowercase() }
        }
        val directed = if (ascending) baseComparator else baseComparator.reversed()
        return nodes.sortedWith(gateComparator.then(dirComparator).then(directed))
    }
}
