package desu.inugram.ui.drawer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import desu.inugram.InuConfig
import desu.inugram.helpers.dialogs.AccountOrderHelper
import desu.inugram.helpers.security.PasscodeHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.DrawerLayoutContainer
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.DividerCell
import org.telegram.ui.Components.CubicBezierInterpolator
import org.telegram.ui.Components.RecyclerListView
import org.telegram.ui.LaunchActivity
import org.telegram.ui.LoginActivity
import kotlin.math.roundToInt

class DrawerAccountsView(
    context: Context,
    private val drawerLayoutContainer: DrawerLayoutContainer,
) : LinearLayout(context) {

    private val accountsAdapter = AccountsAdapter()
    private val divider = DividerCell(context) { Theme.getColor(if (it == Theme.key_divider) Theme.key_dialogGrayLine else it) }
    private var accountsShown = UserConfig.getActivatedAccountsCount() > 1 &&
        MessagesController.getGlobalMainSettings().getBoolean("accountsShown", true)
    private var revealAnimator: ValueAnimator? = null
    private var revealFraction = if (accountsShown) 1f else 0f
        set(value) {
            field = value
            listView.alpha = value
            listView.visibility = if (value == 0f) INVISIBLE else VISIBLE
            requestLayout()
        }
    private var hiddenListHeight = 0
    private val listClip = Rect()

    // at the top the block is a header of the scrollable drawer list, which does the scrolling
    private val atBottom = InuConfig.DRAWER_BOTTOM_ACCOUNTS.value

    private val listView = object : RecyclerListView(context) {
        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            if (atBottom) {
                val cap = AndroidUtilities.displaySize.y / 2
                val size = MeasureSpec.getSize(heightSpec)
                val maxHeight = if (MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED) cap else minOf(cap, size)
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST))
            } else {
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            }
        }

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN && ev.y >= height - hiddenListHeight) return false
            return super.dispatchTouchEvent(ev)
        }
    }

    val profileCell = DrawerProfileCell(context, drawerLayoutContainer, atBottom) { setAccountsShown(!accountsShown, true) }

    init {
        orientation = VERTICAL
        if (atBottom) setPadding(dp(12f), 0, dp(12f), 0)
        listView.alpha = revealFraction
        if (revealFraction == 0f) listView.visibility = INVISIBLE

        divider.setPadding(dp(16f), dp(8f), dp(16f), dp(8f))

        listView.layoutManager = object : LinearLayoutManager(context) {
            override fun canScrollVertically() = atBottom
        }
        listView.adapter = accountsAdapter
        listView.isVerticalScrollBarEnabled = false
        listView.setItemSelectorColorProvider { 0 }
        listView.setOnItemClickListener { view, _ -> onAccountClick(view) }
        attachReorder()

        val children = listOf(divider, listView, profileCell)
        for (child in if (atBottom) children else children.asReversed()) {
            addView(child, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        refresh()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        hiddenListHeight = (listView.measuredHeight * (1f - revealFraction)).roundToInt()
        setMeasuredDimension(measuredWidth, measuredHeight - hiddenListHeight)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        for (i in indexOfChild(listView) + 1 until childCount) getChildAt(i).offsetTopAndBottom(-hiddenListHeight)
        listClip.set(0, 0, listView.width, listView.height - hiddenListHeight)
        listView.clipBounds = listClip
    }

    fun refresh() {
        accountsAdapter.reload()
        accountsAdapter.notifyDataSetChanged()
        listView.setGlowColor(Theme.getColor(Theme.key_chats_menuBackground))
        divider.invalidate()
        val account = UserConfig.selectedAccount
        profileCell.setUser(
            MessagesController.getInstance(account).getUser(UserConfig.getInstance(account).getClientUserId()),
            accountsShown,
        )
    }

    private fun setAccountsShown(value: Boolean, animated: Boolean) {
        if (accountsShown == value) return
        accountsShown = value
        profileCell.setAccountsShown(value, animated)
        MessagesController.getGlobalMainSettings().edit().putBoolean("accountsShown", value).apply()
        revealAnimator?.cancel()
        val target = if (value) 1f else 0f
        if (!animated) {
            revealFraction = target
            return
        }
        revealAnimator = ValueAnimator.ofFloat(revealFraction, target).apply {
            duration = ANIMATION_DURATION
            interpolator = ANIMATION_INTERPOLATOR
            addUpdateListener { revealFraction = it.animatedValue as Float }
            start()
        }
    }

    private fun onAccountClick(view: View) {
        when (view) {
            is DrawerUserCell -> LaunchActivity.instance?.switchToAccount(view.accountNumber, true)
            is DrawerAddCell -> {
                val freeAccount = (UserConfig.MAX_ACCOUNT_COUNT - 1 downTo 0)
                    .firstOrNull { !UserConfig.getInstance(it).isClientActivated } ?: return
                drawerLayoutContainer.parentActionBarLayout.presentFragment(LoginActivity(freeAccount))
            }
        }
        drawerLayoutContainer.inu_drawer?.closeDrawer(false)
    }

    private fun attachReorder() {
        val callback = object : ItemTouchHelper.Callback() {
            override fun isLongPressDragEnabled() = true

            override fun getMovementFlags(rv: RecyclerView, vh: RecyclerView.ViewHolder): Int {
                val dirs = if (vh.itemView is DrawerUserCell) ItemTouchHelper.UP or ItemTouchHelper.DOWN else 0
                return makeMovementFlags(dirs, 0)
            }

            override fun onMove(rv: RecyclerView, source: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
                if (target.itemView !is DrawerUserCell) return false
                return accountsAdapter.swapAccounts(source.adapterPosition, target.adapterPosition)
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {}

            override fun onSelectedChanged(vh: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(vh, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                    listView.cancelClickRunnables(false)
                    vh?.itemView?.isPressed = true
                }
            }

            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                vh.itemView.isPressed = false
                AccountOrderHelper.setVisibleOrder(accountsAdapter.accountNumbers)
            }
        }
        ItemTouchHelper(callback).attachToRecyclerView(listView)
    }

    private inner class AccountsAdapter : RecyclerListView.SelectionAdapter() {
        val accountNumbers = ArrayList<Int>()
        private var canAddAccount = false

        fun reload() {
            accountNumbers.clear()
            for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
                if (UserConfig.getInstance(a).isClientActivated()
                    && (a == UserConfig.selectedAccount || !PasscodeHelper.isAccountHidden(a))
                ) {
                    accountNumbers.add(a)
                }
            }
            AccountOrderHelper.sort(accountNumbers)
            // accountNumbers excludes hidden accounts, so it can't gate the add-account row
            canAddAccount = UserConfig.getActivatedAccountsCount() < UserConfig.MAX_ACCOUNT_COUNT
        }

        fun swapAccounts(from: Int, to: Int): Boolean {
            if (from < 0 || to < 0 || from >= accountNumbers.size || to >= accountNumbers.size) return false
            val tmp = accountNumbers[from]
            accountNumbers[from] = accountNumbers[to]
            accountNumbers[to] = tmp
            notifyItemMoved(from, to)
            return true
        }

        override fun getItemCount() = accountNumbers.size + if (canAddAccount) 1 else 0

        override fun getItemViewType(position: Int) = if (position < accountNumbers.size) TYPE_ACCOUNT else TYPE_ADD_ACCOUNT

        override fun isEnabled(holder: RecyclerView.ViewHolder) = true

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val view = if (viewType == TYPE_ACCOUNT) DrawerUserCell(context) else DrawerAddCell(context)
            view.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            return RecyclerListView.Holder(view)
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            (holder.itemView as? DrawerUserCell)?.setAccount(accountNumbers[position])
        }
    }

    companion object {
        const val ANIMATION_DURATION = 250L

        @JvmField
        val ANIMATION_INTERPOLATOR = CubicBezierInterpolator(0.33, 1.0, 0.68, 1.0)

        private const val TYPE_ACCOUNT = 0
        private const val TYPE_ADD_ACCOUNT = 1
    }
}
