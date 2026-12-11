package com.openui.minecraft.runtime

import com.openui.lang.ActionStep
import com.openui.lang.AstNode
import com.openui.lang.BinaryOperator
import com.openui.lang.OpenUIActionPlanValue
import com.openui.lang.OpenUIArray
import com.openui.lang.OpenUIElement
import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import com.openui.lang.ReactiveAssign
import com.openui.lang.UnaryOperator

internal class TreeSerializer(private val library: RuntimeLibrary) {
    private val statements = LinkedHashMap<String, String>()
    private val identifiers = Regex("[A-Za-z_\\$][A-Za-z0-9_\\$]*")
    private val builtinFunctions = RuntimeLibrary.default().spec["builtinFunctions"].asObject().keys.toSet()
    private val builtinActions = RuntimeLibrary.default().spec["builtinActions"].asObject().keys.toSet()

    fun serialize(root: OpenUIElement, state: OpenUIObject): String {
        val rootId = root.statementId ?: "root"
        val expression = component(root)
        val declarations = state.keys.filter { it.startsWith("$") }.map { "$it = ${value(state[it])}" }
        return (listOf("$rootId = $expression") + statements.filterKeys { it != rootId }.values + declarations).joinToString("\n")
    }

    private fun component(element: OpenUIElement): String {
        val params = library.parser.componentParams(element.typeName)
        val args = params.map { value(element.props[it.name]) }.toMutableList()
        while (args.isNotEmpty() && args.last() == "null" && !params[args.lastIndex].required) args.removeLast()
        return args.joinToString(", ", "${element.typeName}(", ")")
    }

    private fun value(value: OpenUIValue?): String = when (value) {
        is OpenUIElement -> {
            val id = value.statementId
            if (id == null) component(value)
            else {
                if (id !in statements) {
                    // Aliases and nested named nodes are registered after their children.
                    val expression = component(value)
                    statements[id] = "$id = $expression"
                }
                id
            }
        }
        is OpenUIObject -> value.keys.joinToString(", ", "{", "}") { "${key(it)}: ${value(value[it])}" }
        is OpenUIArray -> value.items.joinToString(", ", "[", "]", transform = ::value)
        is OpenUIActionPlanValue -> {
            val steps = value.steps.mapNotNull(::action)
            steps.singleOrNull() ?: steps.joinToString(", ", "Action([", "])")
        }
        is ReactiveAssign -> {
            val body = value.expr
            if (body is AstNode.StateRef && body.name == "\$value") value.target
            else "${value.target} = ${ast(body)}"
        }
        else -> value?.toJson() ?: "null"
    }

    private fun action(step: ActionStep): String? = when (step) {
        is ActionStep.ContinueConversation -> listOfNotNull(
            OpenUIValue.of(step.message).toJson(),
            step.context?.let(::value),
        ).joinToString(", ", "@ToAssistant(", ")")
        is ActionStep.OpenUrl -> "@OpenUrl(${OpenUIValue.of(step.url).toJson()})"
        is ActionStep.SetState -> "@Set(${step.target}, ${ast(step.valueAst)})"
        is ActionStep.Reset -> step.targets.joinToString(", ", "@Reset(", ")")
        is ActionStep.Run -> "@Run(${step.statementId})"
        is ActionStep.Custom -> library.actionParameters(step.name).joinToString(", ", "@${step.name}(", ")") { value(step.params[it]) }
        is ActionStep.Unknown -> null
    }

    private fun ast(node: AstNode): String = when (node) {
        is AstNode.Str -> OpenUIValue.of(node.value).toJson()
        is AstNode.Bool -> node.value.toString()
        is AstNode.Num -> OpenUIValue.of(node.value).toJson()
        is AstNode.Null -> "null"
        is AstNode.Arr -> node.elements.joinToString(", ", "[", "]", transform = ::ast)
        is AstNode.Obj -> node.keys.zip(node.values).joinToString(", ", "{", "}") { (name, item) -> "${key(name)}: ${ast(item)}" }
        is AstNode.StateRef -> node.name
        is AstNode.Ref -> node.name
        is AstNode.Ph -> node.name
        is AstNode.RuntimeRef -> node.name
        is AstNode.BinOp -> "(${ast(node.left)} ${operator(node.op)} ${ast(node.right)})"
        is AstNode.UnaryOp -> if (node.op == UnaryOperator.Neg) "(-${ast(node.operand)})" else "(!${ast(node.operand)})"
        is AstNode.Ternary -> "(${ast(node.cond)} ? ${ast(node.then)} : ${ast(node.otherwise)})"
        is AstNode.Member -> "${ast(node.obj)}.${node.field}"
        is AstNode.Index -> "${ast(node.obj)}[${ast(node.index)}]"
        is AstNode.Assign -> "${node.target} = ${ast(node.value)}"
        is AstNode.Value -> value(node.value)
        is AstNode.Comp -> {
            val name = node.name
            val prefix = if (node.isFunctionCall || name in builtinFunctions || name in builtinActions) "@" else ""
            node.args.joinToString(", ", "$prefix$name(", ")", transform = ::ast)
        }
    }

    private fun key(name: String): String = if (identifiers.matches(name)) name else OpenUIValue.of(name).toJson()

    private fun operator(op: BinaryOperator): String = when (op) {
        BinaryOperator.Add -> "+"
        BinaryOperator.Sub -> "-"
        BinaryOperator.Mul -> "*"
        BinaryOperator.Div -> "/"
        BinaryOperator.Mod -> "%"
        BinaryOperator.Eq -> "=="
        BinaryOperator.Ne -> "!="
        BinaryOperator.Gt -> ">"
        BinaryOperator.Lt -> "<"
        BinaryOperator.Ge -> ">="
        BinaryOperator.Le -> "<="
        BinaryOperator.And -> "&&"
        BinaryOperator.Or -> "||"
    }
}
