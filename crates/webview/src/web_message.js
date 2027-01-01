// One object of `addWebMessageListener` (see `web_message`), made in a new script context
// before the page's own scripts run. `send` is the native function that takes the page's
// message. Returns the object for the page and the function that hands it a reply.
(function (send) {
    var target = new EventTarget(), dispatch = target.dispatchEvent.bind(target);
    var Message = MessageEvent, handler = null;
    target.addEventListener('message', function (event) {
        if (handler) handler.call(object, event);
    });
    var object = {
        postMessage: function postMessage(message, ports) {
            if (typeof message !== 'string') {
                throw new TypeError('postMessage: the message must be a string');
            }
            if (ports && ports.length) {
                throw new TypeError('postMessage: message ports are not supported');
            }
            send(message);
        },
        addEventListener: target.addEventListener.bind(target),
        removeEventListener: target.removeEventListener.bind(target),
        get onmessage() { return handler; },
        set onmessage(f) { handler = typeof f === 'function' ? f : null; }
    };
    return [object, function (data) { dispatch(new Message('message', { data: data })); }];
})
