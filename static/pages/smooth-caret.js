/**
 * Smooth Caret — 为 input/textarea 添加平滑光标动画
 * 用法：页面加载后调用 initSmoothCarets()
 *
 * 原理：只隐藏原生光标，自定义光标 div 叠加在原生文字上方。
 * 不隐藏原生文字，即使脚本出错输入框依然可用。
 */
function initSmoothCarets(selector) {
  selector = selector || 'input[type="text"], input[type="email"], textarea';
  var inputs = document.querySelectorAll(selector);
  for (var i = 0; i < inputs.length; i++) {
    var input = inputs[i];
    if (input.dataset.smoothCaret) continue;
    if (input.type === 'datetime-local' || input.type === 'file' || input.type === 'date' || input.type === 'time') continue;
    input.dataset.smoothCaret = '1';
    new SmoothCaret(input);
  }
}

function SmoothCaret(input) {
  this.input = input;
  this.blinkTimer = null;
  this.wrapper = null;
  this.caret = null;
  this.measureLayer = null;
  this._lastCaretIndex = -1;
  this._lastScrollTop = -1;
  this._lastScrollLeft = -1;
  this._rafId = null;
  this._onSelectionChange = null;
  this.init();
}

SmoothCaret.prototype.init = function () {
  var input = this.input;
  var cs = getComputedStyle(input);

  // 包裹容器（textarea 在 flex 容器内需要 flex:1 以保持撑满）
  var wrapper = document.createElement('div');
  wrapper.style.cssText = input.tagName === 'TEXTAREA'
    ? 'position:relative;display:flex;flex:1;width:100%;min-height:0;'
    : 'position:relative;display:block;width:100%;';
  input.parentNode.insertBefore(wrapper, input);
  wrapper.appendChild(input);
  this.wrapper = wrapper;

  // 只隐藏原生光标，保留原生文字
  input.style.caretColor = 'transparent';

  // 测量层：与 input 样式一致，用于计算光标坐标
  var measureLayer = document.createElement('div');
  measureLayer.style.cssText =
    'position:absolute;top:0;left:0;' +
    'width:' + input.offsetWidth + 'px;' +
    'height:' + input.offsetHeight + 'px;' +
    'padding:' + cs.padding + ';' +
    // 复制边框宽度，否则测量层内容区会比 input 少 1px，居中文本会整体偏移
    'border-width:' + cs.borderTopWidth + ' ' + cs.borderRightWidth + ' ' +
      cs.borderBottomWidth + ' ' + cs.borderLeftWidth + ';' +
    'border-style:solid;border-color:transparent;' +
    'font-size:' + cs.fontSize + ';' +
    'font-family:' + cs.fontFamily + ';' +
    'line-height:' + cs.lineHeight + ';' +
    'letter-spacing:' + cs.letterSpacing + ';' +
    'word-spacing:' + cs.wordSpacing + ';' +
    'text-align:' + cs.textAlign + ';' +
    'text-indent:' + cs.textIndent + ';' +
    'white-space:' + cs.whiteSpace + ';' +
    'word-break:' + cs.wordBreak + ';' +
    'overflow-wrap:' + cs.overflowWrap + ';' +
    'visibility:hidden;pointer-events:none;z-index:-1;' +
    'box-sizing:border-box;';
  wrapper.appendChild(measureLayer);
  this.measureLayer = measureLayer;

  // 自定义光标（跟随主题变量，确保深浅色纸面下均有高对比度）
  var caret = document.createElement('div');
  var lineHeight = parseFloat(cs.lineHeight) || parseFloat(cs.fontSize) * 1.6;
  caret.style.cssText =
    'position:absolute;width:2.5px;height:' + lineHeight + 'px;' +
    'background:var(--wax,var(--ink,currentColor));border-radius:1.5px;top:0;left:0;opacity:0;' +
    'transition:left 80ms cubic-bezier(0.25,0.1,0.25,1),top 80ms cubic-bezier(0.25,0.1,0.25,1),opacity 120ms;' +
    'z-index:5;pointer-events:none;';
  wrapper.appendChild(caret);
  this.caret = caret;

  // 事件绑定
  var self = this;
  input.addEventListener('input', function () { self.update('input'); });
  input.addEventListener('click', function () { self.update('click'); });
  input.addEventListener('mouseup', function () { self.update('mouseup'); });
  input.addEventListener('focus', function () { self.onFocus(); });
  input.addEventListener('blur', function () { self.onBlur(); });
  input.addEventListener('scroll', function () { self.update('scroll'); });
  input.addEventListener('touchstart', function () { self.update('touch'); });
  input.addEventListener('touchend', function () { self.update('touch'); });
  input.addEventListener('keydown', function (e) {
    if (['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown', 'Home', 'End', 'Backspace', 'Delete'].indexOf(e.key) !== -1) {
      requestAnimationFrame(function () { self.update('arrow'); });
    }
  });
  input.addEventListener('keyup', function (e) {
    if (['ArrowUp', 'ArrowDown', 'PageUp', 'PageDown', 'Backspace', 'Delete'].indexOf(e.key) !== -1) {
      self.update('arrow');
    }
  });

  // selectionchange 捕获所有光标移动（包括手机长按空格移动光标），并在节点卸载后自动清理
  this._onSelectionChange = function () {
    if (!self.input.isConnected) {
      self.destroy();
      return;
    }
    if (document.activeElement === self.input) {
      self.update('selection');
    }
  };
  document.addEventListener('selectionchange', this._onSelectionChange);

  if (document.activeElement === input) this.onFocus();
};

SmoothCaret.prototype.measureCaretPos = function (caretIndex) {
  var text = this.input.value;
  var layer = this.measureLayer;

  // 同步尺寸
  layer.style.width = this.input.offsetWidth + 'px';
  layer.style.height = this.input.offsetHeight + 'px';
  layer.textContent = '';

  if (caretIndex > 0) {
    layer.appendChild(document.createTextNode(text.substring(0, caretIndex)));
  }
  var marker = document.createElement('span');
  marker.textContent = '​'; // 零宽空格
  layer.appendChild(marker);
  if (caretIndex < text.length) {
    layer.appendChild(document.createTextNode(text.substring(caretIndex)));
  }

  var wrapperRect = this.wrapper.getBoundingClientRect();
  var markerRect = marker.getBoundingClientRect();

  return {
    x: markerRect.left - wrapperRect.left - this.input.scrollLeft,
    y: markerRect.top - wrapperRect.top - this.input.scrollTop,
    lineHeight: markerRect.height || 0
  };
};

SmoothCaret.prototype.update = function (reason) {
  var caretIndex = this.input.selectionStart;
  if (caretIndex == null) caretIndex = this.input.value.length;
  var scrollTop = this.input.scrollTop;
  var scrollLeft = this.input.scrollLeft;

  // 光标位置和滚动位置都没变则跳过
  if (reason === 'selection' && caretIndex === this._lastCaretIndex
      && scrollTop === this._lastScrollTop && scrollLeft === this._lastScrollLeft) return;
  this._lastCaretIndex = caretIndex;
  this._lastScrollTop = scrollTop;
  this._lastScrollLeft = scrollLeft;

  var pos = this.measureCaretPos(caretIndex);

  var cs = getComputedStyle(this.input);
  var isSingleLine = this.input.tagName === 'INPUT';
  var paddingTop = parseFloat(cs.paddingTop) || 0;
  var paddingBottom = parseFloat(cs.paddingBottom) || 0;
  var paddingLeft = parseFloat(cs.paddingLeft) || 0;
  var borderTop = parseFloat(cs.borderTopWidth) || 0;
  var borderLeft = parseFloat(cs.borderLeftWidth) || 0;
  var offsetTop = this.input.offsetTop || 0;
  var offsetLeft = this.input.offsetLeft || 0;
  var fontSize = parseFloat(cs.fontSize) || 16;

  // 光标高度取文字实际盒子高度（inline 标记的 rect），比 line-height 更贴近原生光标
  var caretHeight = pos.lineHeight || fontSize * 1.2;

  // 内容区上下边界
  var contentTop = offsetTop + borderTop + paddingTop;
  var contentBottom = offsetTop + borderTop + this.input.clientHeight - paddingBottom;

  // 关键：用文字中心点定位，而不是行盒顶边
  // - textarea：测量层标记的垂直中心就是行盒中心，避免半个行距的下沉
  // - input：单行文字在内容区里垂直居中，直接用内容区中心
  var centerY = isSingleLine
    ? (contentTop + contentBottom) / 2
    : pos.y + caretHeight / 2;

  var top = centerY - caretHeight / 2;
  if (top < contentTop) top = contentTop;
  if (top + caretHeight > contentBottom) top = contentBottom - caretHeight;

  var left = pos.x;
  var minLeft = offsetLeft + borderLeft + paddingLeft;
  if (left < minLeft) left = minLeft;

  this.caret.style.height = caretHeight + 'px';
  this.caret.style.left = left + 'px';
  this.caret.style.top = top + 'px';

  if (['input', 'click', 'mouseup', 'focus'].indexOf(reason) !== -1) {
    this.caret.style.animation = 'none';
    this.caret.style.opacity = '1';
    this.restartBlink();
  }
};

SmoothCaret.prototype.onFocus = function () {
  this.caret.style.opacity = '1';
  this.update('focus');
  this.restartBlink();
  this._startPolling();
};

SmoothCaret.prototype.onBlur = function () {
  this._lastCaretIndex = -1;
  this._lastScrollTop = -1;
  this._lastScrollLeft = -1;
  this._stopPolling();
  this.caret.style.opacity = '0';
  this.caret.style.animation = 'none';
  clearTimeout(this.blinkTimer);
};

SmoothCaret.prototype._startPolling = function () {
  if (this._rafId) return;
  var self = this;
  this._lastScrollTop = this.input.scrollTop;
  this._lastScrollLeft = this.input.scrollLeft;
  var poll = function () {
    if (!self._rafId) return;
    if (!self.input.isConnected) {
      self.destroy();
      return;
    }
    var st = self.input.scrollTop;
    var sl = self.input.scrollLeft;
    if (st !== self._lastScrollTop || sl !== self._lastScrollLeft) {
      self._lastScrollTop = st;
      self._lastScrollLeft = sl;
      self.update('poll');
    }
    self._rafId = requestAnimationFrame(poll);
  };
  this._rafId = requestAnimationFrame(poll);
};

SmoothCaret.prototype._stopPolling = function () {
  if (this._rafId) {
    cancelAnimationFrame(this._rafId);
    this._rafId = null;
  }
};

SmoothCaret.prototype.destroy = function () {
  this._stopPolling();
  clearTimeout(this.blinkTimer);
  this.blinkTimer = null;
  if (this._onSelectionChange) {
    document.removeEventListener('selectionchange', this._onSelectionChange);
    this._onSelectionChange = null;
  }
};

SmoothCaret.prototype.restartBlink = function () {
  var caret = this.caret;
  clearTimeout(this.blinkTimer);
  this.blinkTimer = setTimeout(function () {
    caret.style.animation = 'sc-blink-anim 1s step-end infinite';
  }, 530);
};
